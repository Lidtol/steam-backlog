package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.exception.AppException;
import io.github.lidtol.steambacklog.exception.PrivateProfileException;
import io.github.lidtol.steambacklog.model.AchievementProgress;
import io.github.lidtol.steambacklog.model.Game;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.model.SteamAppKey;
import io.github.lidtol.steambacklog.repository.AchievementProgressRepository;
import io.github.lidtol.steambacklog.repository.GameRepository;
import io.github.lidtol.steambacklog.steam.SteamSource.Achievements;
import io.github.lidtol.steambacklog.steam.SteamSource;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Logros de cada usuario, como parte del enriquecimiento en segundo plano: {@link EnrichmentService} llama a
 * {@link #checkNext()} en cada pasada. Antes los pedía el navegador al pulsar un botón y el servidor no los conocía.
 * <p>
 * Para no gastar peticiones solo se pregunta por los juegos con horas (sin jugar no puedes tener logros) y que
 * tienen logros según la ficha de la tienda. Un juego vuelve a la cola cuando cambian sus minutos jugados.
 * <p>
 * No hace falta reservar las filas como en la cola de game: consultar dos veces los mismos logros no estropea nada,
 * solo gasta una petición.
 */
@Service
public class AchievementService {

    private static final Logger log = LoggerFactory.getLogger(AchievementService.class);

    private final AchievementProgressRepository progress;
    private final GameRepository games;
    private final SteamSource steam;
    private final TransactionTemplate tx;

    AchievementService(AchievementProgressRepository progress, GameRepository games, SteamSource steam,
                       TransactionTemplate tx) {
        this.progress = progress;
        this.games = games;
        this.steam = steam;
        this.tx = tx;
    }

    /** Encola los juegos con horas de una biblioteca que no se han consultado nunca o se han jugado desde entonces. */
    public void enqueue(String steamid, Iterable<OwnedGame> library, int priority) {
        Runnable once = () -> tx.executeWithoutResult(s -> {
            Map<Long, AchievementProgress> known = progress.findBySteamid(steamid).stream()
                    .collect(Collectors.toMap(AchievementProgress::getAppid, Function.identity()));
            for (OwnedGame g : library) {
                if (g.getMinutes() <= 0) continue;
                AchievementProgress a = known.getOrDefault(g.getAppid(), new AchievementProgress(steamid, g.getAppid()));
                a.enqueue(g.getMinutes(), priority);
                progress.save(a);
            }
        });
        try {
            once.run();
        } catch (DataIntegrityViolationException e) {
            once.run(); // otra petición ha encolado la misma biblioteca a la vez: la segunda vez ya encuentra las filas
        }
    }

    /** Logros por consultar de un usuario. */
    public long pending(String steamid) {
        return progress.countBySteamidAndState(steamid, AchievementProgress.PENDING);
    }

    /**
     * Consulta los logros del siguiente juego de la cola. Devuelve false si no queda nada que se pueda consultar ya.
     */
    public boolean checkNext() {
        Optional<AchievementProgress> next = tx.execute(s ->
                progress.nextToCheck(PageRequest.ofSize(1)).stream().findFirst());
        if (next == null || next.isEmpty()) return false;
        AchievementProgress a = next.get();
        Game game = games.findById(a.getAppid()).orElse(null);
        boolean none = game != null && (Game.STORE_MISSING.equals(game.getStoreState())
                || Integer.valueOf(0).equals(game.getAchievementsTotal()));
        if (none) {
            save(a, row -> row.done(0, 0)); // sin logros: no hay nada que preguntar
            return true;
        }
        try {
            Achievements got = steam.achievements(a.getSteamid(), String.valueOf(a.getAppid()));
            save(a, row -> row.done(got.achieved(), got.total()));
        } catch (PrivateProfileException e) {
            // Perfil privado: ninguno de sus juegos va a responder. Se vuelve a probar cuando juegue más.
            tx.executeWithoutResult(s -> progress.failPending(a.getSteamid()));
            log.info("Logros de {} no visibles: perfil privado", a.getSteamid());
        } catch (AppException e) {
            save(a, AchievementProgress::failed);
            log.warn("No se han podido consultar los logros de {} en {}: {}", a.getSteamid(), a.getAppid(),
                    e.getMessage());
        } catch (RuntimeException e) {
            save(a, AchievementProgress::failed);
            log.warn("No se han podido consultar los logros de {} en {}: {}", a.getSteamid(), a.getAppid(), e.toString());
        }
        return true;
    }

    /**
     * Guarda el resultado, salvo que mientras tanto se haya vuelto a encolar con otros minutos: entonces lo nuevo
     * manda y se consultará otra vez.
     */
    private void save(AchievementProgress checked, Consumer<AchievementProgress> change) {
        tx.executeWithoutResult(s -> progress.findById(new SteamAppKey(checked.getSteamid(), checked.getAppid()))
                .filter(row -> row.getMinutes() == checked.getMinutes())
                .ifPresent(row -> {
                    change.accept(row);
                    progress.save(row);
                }));
    }
}

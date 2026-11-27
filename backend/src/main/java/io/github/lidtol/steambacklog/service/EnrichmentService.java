package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.EnrichmentDto;
import io.github.lidtol.steambacklog.exception.ApiException;
import io.github.lidtol.steambacklog.model.Game;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.repository.GameRepository;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.StateCount;
import io.github.lidtol.steambacklog.steam.SteamSource;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Enriquecimiento automático: rellena en segundo plano lo que los recomendadores necesitan de la tienda de Steam
 * (ficha, etiquetas y reseñas) de los juegos de cada biblioteca que se carga, sin que el usuario tenga que pulsar nada
 * ni dejar la pestaña abierta.
 * <ul>
 *   <li>La cola es la propia tabla game (columnas enrich_* de V7). Al reiniciar el backend no hay nada que reconstruir:
 *       lo pendiente sigue en la base de datos y el proceso continúa por donde iba.</li>
 *   <li>Un único proceso con {@code @Scheduled}: cada pocos segundos coge juegos de la cola, de uno en uno. No tiene
 *       sentido hacerlo en paralelo porque todas las peticiones a la tienda pasan igualmente por la cola de
 *       {@code StoreClient}, que ya pone la separación entre peticiones y el bloqueo por 429.</li>
 *   <li>Si Steam limita (429), el proceso se detiene lo que diga Steam y el juego vuelve a la cola sin contarlo como
 *       fallo. Cualquier otro error cuenta como intento; a los {@value #MAX_ATTEMPTS} se marca como fallido y se
 *       vuelve a probar al cabo de un día, la próxima vez que se cargue la biblioteca.</li>
 *   <li>Después de los juegos, en la misma pasada, los logros de cada usuario ({@link AchievementService}). Van por la
 *       Web API de Steam y no por la tienda, así que no esperan a la pausa por 429 de la tienda.</li>
 * </ul>
 */
@Service
public class EnrichmentService {

    private static final Logger log = LoggerFactory.getLogger(EnrichmentService.class);

    /** Pasado este tiempo, los datos de la tienda de un juego se consideran antiguos y se vuelven a pedir. */
    static final Duration STALE = Duration.ofDays(30);
    static final int MAX_ATTEMPTS = 3;
    /** Espera tras un fallo: se multiplica por el número de intentos (5, 10 min...). */
    static final Duration RETRY = Duration.ofMinutes(5);
    /** Tras {@value #MAX_ATTEMPTS} fallos no se vuelve a intentar hasta pasado este tiempo. */
    static final Duration FAILED_RETRY = Duration.ofDays(1);
    /**
     * Cuánto dura la reserva de un juego mientras se procesa. Si el backend se para a medias, el juego vuelve a estar
     * disponible al acabar este tiempo. Da de sobra para tres peticiones aunque esperen turno en la cola de la tienda.
     */
    static final Duration LEASE = Duration.ofMinutes(5);
    /** Juegos por pasada como mucho, para que el proceso no se quede ocupado demasiado rato seguido. */
    static final int BATCH = 20;
    /** Tus juegos más jugados van primero: con ellos se calcula tu perfil (como PROFILE_GAMES en el frontend). */
    static final int PROFILE_GAMES = 30;
    /**
     * Lo que se suma a la prioridad de los juegos de una biblioteca ajena (la de un amigo o un perfil que miras), para
     * que vayan detrás de todos los tuyos. La cola es una sola y a cinco segundos por juego, si se mezclan, tu barra
     * de progreso puede esperar a cientos de juegos de otra persona.
     */
    static final int OTHER_OFFSET = 3;

    private final SteamSource steam;
    private final GameRepository games;
    private final OwnedGameRepository owned;
    private final TransactionTemplate tx;
    private final AchievementService achievements;
    /** Hasta cuándo no se pide nada a la tienda porque Steam ha respondido 429. */
    private volatile Instant pausedUntil = Instant.MIN;

    EnrichmentService(SteamSource steam, GameRepository games, OwnedGameRepository owned, TransactionTemplate tx,
                      AchievementService achievements) {
        this.steam = steam;
        this.games = games;
        this.owned = owned;
        this.tx = tx;
        this.achievements = achievements;
    }

    /**
     * Pone en la cola los juegos de la biblioteca que no tienen datos de la tienda, los tienen antiguos o fallaron
     * hace tiempo. Prioridad: 0 tus {@value #PROFILE_GAMES} más jugados, 1 los que no has jugado (tu backlog),
     * 2 el resto. Si la biblioteca no es tuya, lo mismo más {@value #OTHER_OFFSET} (3, 4 y 5). Un juego que tengáis
     * los dos se queda con la prioridad más baja: la tuya.
     *
     * @param own es la biblioteca del usuario con sesión
     */
    public void enqueue(List<OwnedGame> library, boolean own) {
        if (library.isEmpty()) return;
        int offset = own ? 0 : OTHER_OFFSET;
        Map<Long, Integer> priority = new HashMap<>();
        library.stream()
                .sorted(Comparator.comparingLong(OwnedGame::getMinutes).reversed())
                .forEach(g -> priority.put(g.getAppid(), offset
                        + (priority.size() < PROFILE_GAMES && g.getMinutes() > 0 ? 0 : g.getMinutes() == 0 ? 1 : 2)));
        Map<Long, String> names = library.stream()
                .collect(Collectors.toMap(OwnedGame::getAppid, OwnedGame::getName, (a, b) -> a));
        enqueue(priority, names);
    }

    /**
     * Pone en la cola, con prioridad 1, los juegos que el colaborativo acaba de recomendar. Suelen venir de
     * bibliotecas de amigos, que se guardan sin enriquecer: sin esto no tendrían etiquetas para explicar la
     * recomendación («Porque se parece a...») ni se sabría si son un juego de verdad.
     *
     * @param names appid → nombre
     */
    public void enqueueSuggested(Map<Long, String> names) {
        if (names.isEmpty()) return;
        Map<Long, Integer> priority = new HashMap<>();
        names.keySet().forEach(id -> priority.put(id, 1));
        enqueue(priority, names);
    }

    private void enqueue(Map<Long, Integer> priority, Map<Long, String> names) {
        Runnable once = () -> tx.executeWithoutResult(s -> {
            Instant now = Instant.now();
            Map<Long, Game> known = games.findAllById(priority.keySet()).stream()
                    .collect(Collectors.toMap(Game::getAppid, Function.identity()));
            for (var e : priority.entrySet()) {
                Game g = known.get(e.getKey());
                if (g == null) {
                    g = new Game(e.getKey());
                    g.describe(names.get(e.getKey()), null, null);
                } else if (!needsEnrichment(g, now)) {
                    continue;
                }
                g.enqueue(e.getValue());
                games.save(g);
            }
        });
        try {
            once.run();
        } catch (DataIntegrityViolationException e) {
            once.run(); // otra petición ha creado alguno de estos juegos a la vez: la segunda vez ya los encuentra
        }
    }

    private static boolean needsEnrichment(Game g, Instant now) {
        if (g.getEnrichState() == null || g.getEnrichState().equals(Game.ENRICH_PENDING)) return true;
        if (g.getEnrichState().equals(Game.ENRICH_DONE)) {
            return g.getEnrichedAt() == null || g.getEnrichedAt().isBefore(now.minus(STALE));
        }
        return g.getEnrichNextAt() == null || !g.getEnrichNextAt().isAfter(now); // fallido hace tiempo
    }

    /**
     * Progreso de la biblioteca guardada de un usuario. Si tiene juegos que nunca se han encolado (una biblioteca
     * cargada antes de existir el enriquecimiento, o que el navegador ha sacado de su caché sin volver a descargarla),
     * se encolan ahora: así basta con abrir la app para que empiece.
     */
    public EnrichmentDto progress(String steamid) {
        Map<String, Long> by = count(steamid);
        if (by.containsKey(null)) {
            enqueue(owned.findBySteamid(steamid), true);
            by = count(steamid);
        }
        return new EnrichmentDto(
                by.getOrDefault(Game.ENRICH_PENDING, 0L) + by.getOrDefault(null, 0L),
                by.getOrDefault(Game.ENRICH_DONE, 0L),
                by.getOrDefault(Game.ENRICH_FAILED, 0L),
                achievements.pending(steamid));
    }

    private Map<String, Long> count(String steamid) {
        Map<String, Long> by = new HashMap<>();
        for (StateCount c : games.enrichmentOf(steamid)) by.put(c.state(), c.games());
        return by;
    }

    /**
     * Una pasada del proceso: coge juegos de la cola de uno en uno hasta que no quedan, se llega a {@value #BATCH} o
     * Steam pide que paremos; después, hasta {@value #BATCH} consultas de logros. Spring no la vuelve a lanzar hasta que acaba (fixedDelay cuenta desde el final).
     */
    @Scheduled(initialDelayString = "${app.enrichment.initial-delay-ms:2000}",
            fixedDelayString = "${app.enrichment.delay-ms:2000}")
    public void work() {
        for (int i = 0; i < BATCH && Instant.now().isAfter(pausedUntil); i++) {
            Optional<Long> next = reserveNext();
            if (next.isEmpty()) break;
            process(next.get());
        }
        for (int i = 0; i < BATCH; i++) {
            if (!achievements.checkNext()) return;
        }
    }

    /** El siguiente juego de la cola, ya reservado para este proceso (vacío si no queda ninguno disponible). */
    private Optional<Long> reserveNext() {
        return tx.execute(s -> {
            Instant now = Instant.now();
            for (long appid : games.nextToEnrich(now, PageRequest.ofSize(5))) {
                if (games.reserve(appid, now, now.plus(LEASE)) == 1) return Optional.of(appid);
            }
            return Optional.<Long>empty();
        });
    }

    private void process(long appid) {
        try {
            steam.enrich(String.valueOf(appid));
            update(appid, g -> g.enriched(Instant.now()));
        } catch (ApiException e) {
            if (e.status() == 429) {
                // Steam ha limitado las peticiones: se para todo lo que diga y el juego espera sin contar un fallo
                int secs = e.retryAfter() == null ? 300 : e.retryAfter();
                pausedUntil = Instant.now().plusSeconds(secs);
                update(appid, g -> g.enrichPostponed(pausedUntil));
                log.info("Enriquecimiento en pausa {} s: Steam ha limitado las peticiones", secs);
            } else {
                failed(appid, e.getMessage());
            }
        } catch (RuntimeException e) {
            failed(appid, e.toString());
        }
    }

    private void failed(long appid, String error) {
        update(appid, g -> {
            boolean giveUp = g.getEnrichAttempts() + 1 >= MAX_ATTEMPTS;
            Instant retry = Instant.now().plus(giveUp ? FAILED_RETRY : RETRY.multipliedBy(g.getEnrichAttempts() + 1));
            g.enrichFailed(error, retry, giveUp);
        });
        log.warn("No se ha podido enriquecer el juego {}: {}", appid, error);
    }

    private void update(long appid, Consumer<Game> change) {
        tx.executeWithoutResult(s -> games.findById(appid).ifPresent(g -> {
            change.accept(g);
            games.save(g);
        }));
    }
}

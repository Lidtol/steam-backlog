package io.github.lidtol.steambacklog.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.dto.EnrichmentDto;
import io.github.lidtol.steambacklog.exception.PrivateProfileException;
import io.github.lidtol.steambacklog.exception.SteamRateLimitedException;
import io.github.lidtol.steambacklog.exception.SteamUnavailableException;
import io.github.lidtol.steambacklog.model.AchievementProgress;
import io.github.lidtol.steambacklog.model.Game;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.model.Profile;
import io.github.lidtol.steambacklog.repository.AchievementProgressRepository;
import io.github.lidtol.steambacklog.repository.GameRepository;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import io.github.lidtol.steambacklog.steam.SteamSource;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * La cola de enriquecimiento con una tienda de mentira que hace lo que cada test le pide (fallar, responder 429...).
 * Usa su propia base de datos en memoria y el proceso programado de este contexto no arranca (retraso de una hora):
 * así ningún otro proceso le quita los juegos y cada pasada se lanza a mano con {@code work()}.
 */
@SpringBootTest(properties = {
        "steam.api-key=",
        "spring.datasource.url=jdbc:h2:mem:enrichment_queue;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.enrichment.initial-delay-ms=3600000"})
@ActiveProfiles("offline")
class EnrichmentQueueTests {

    private static final String USER = "76561198000000077";

    @Autowired
    GameRepository games;

    @Autowired
    OwnedGameRepository owned;

    @Autowired
    ProfileRepository profiles;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AchievementProgressRepository progress;

    /** Tienda de mentira: apunta qué juegos le piden y, para cada uno, puede fallar como se le diga. */
    static class Store implements SteamSource {
        final List<Long> asked = new CopyOnWriteArrayList<>();
        final Map<Long, RuntimeException> errors = new HashMap<>();
        /** Logros: a quién y de qué juego se han pedido, y qué responder (todos conseguidos de 10 si no se dice). */
        final List<String> achievementsAsked = new CopyOnWriteArrayList<>();
        final Map<Long, RuntimeException> achievementErrors = new HashMap<>();

        @Override
        public void enrich(String appid) {
            asked.add(Long.parseLong(appid));
            RuntimeException e = errors.get(Long.parseLong(appid));
            if (e != null) throw e;
        }

        // Lo demás no lo usa el enriquecimiento
        @Override public Optional<String> resolveVanity(String vanity) { return Optional.empty(); }
        @Override public Optional<String> personaName(String steamid) { return Optional.empty(); }
        @Override public Optional<List<Game>> ownedGames(String steamid) { return Optional.empty(); }
        @Override
        public Achievements achievements(String steamid, String appid) {
            achievementsAsked.add(steamid + "/" + appid);
            RuntimeException e = achievementErrors.get(Long.parseLong(appid));
            if (e != null) throw e;
            return new Achievements(10, 10);
        }

        @Override public StoreInfo storeInfo(String appid) { return new StoreInfo(false, null, null); }
        @Override public List<String> tags(String appid) { return List.of(); }
        @Override public List<String> friends(String steamid) { return List.of(); }
        @Override public Optional<List<String>> knownTags(String appid) { return Optional.empty(); }
        @Override public Optional<Reviews> knownReviews(String appid) { return Optional.empty(); }
    }

    private Store store;
    private EnrichmentService enrichment;
    private AchievementService achievements;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("delete from achievement_progress");
        jdbc.update("delete from owned_game");
        jdbc.update("delete from game");
        store = new Store();
        achievements = new AchievementService(progress, games, store, tx);
        enrichment = new EnrichmentService(store, games, owned, tx, achievements);
    }

    /** Guarda una biblioteca (appid → minutos) como lo haría LibraryService y la devuelve. */
    private List<OwnedGame> library(long... appidAndMinutes) {
        return library(USER, appidAndMinutes);
    }

    private List<OwnedGame> library(String steamid, long... appidAndMinutes) {
        profiles.saveAndFlush(new Profile(steamid, Instant.now()));
        jdbc.update("delete from owned_game where steamid = ?", steamid);
        List<OwnedGame> list = new ArrayList<>();
        for (int i = 0; i < appidAndMinutes.length; i += 2) {
            list.add(new OwnedGame(steamid, appidAndMinutes[i], "Juego " + appidAndMinutes[i], appidAndMinutes[i + 1], 0));
        }
        return owned.saveAll(list);
    }

    /** Pasa la biblioteca por la cola de la tienda y deja el número de logros de cada juego (appid → logros). */
    private void withStore(List<OwnedGame> library, Map<Long, Integer> achievementsTotal) {
        enrichment.enqueue(library, true);
        enrichment.work();
        achievementsTotal.forEach((appid, total) -> change(appid, g -> g.setAchievementsTotal(total)));
        store.asked.clear();
    }

    private AchievementProgress achievementsOf(String steamid, long appid) {
        return progress.findById(new AchievementProgress.Key(steamid, appid)).orElseThrow();
    }

    private Game game(long appid) {
        return games.findById(appid).orElseThrow();
    }

    private void change(long appid, Consumer<Game> c) {
        tx.executeWithoutResult(s -> {
            Game g = game(appid);
            c.accept(g);
            games.save(g);
        });
    }

    @Test
    void primeroLosMasJugadosLuegoLosNoJugadosYAlFinalElResto() {
        // 31 juegos jugados (del 1 al 31, con más horas cuanto menor el appid) y 2 sin jugar
        long[] data = new long[2 * 33];
        for (int i = 0; i < 31; i++) {
            data[2 * i] = i + 1;
            data[2 * i + 1] = 1000 - i;
        }
        data[62] = 100; // y dos sin jugar (0 minutos)
        data[64] = 101;
        enrichment.enqueue(library(data), true);

        enrichment.work(); // de 20 en 20
        enrichment.work();

        assertThat(store.asked).hasSize(33);
        assertThat(store.asked.subList(0, 30)).allMatch(id -> id <= 30); // los 30 más jugados
        assertThat(store.asked.subList(30, 32)).containsExactly(100L, 101L); // el backlog sin tocar
        assertThat(store.asked.get(32)).isEqualTo(31L); // jugado, pero fuera de los 30 primeros
        assertThat(enrichment.progress(USER)).isEqualTo(new EnrichmentDto(0, 33, 0, 0));
        assertThat(game(100).getName()).isEqualTo("Juego 100"); // se crea con el nombre de la biblioteca
    }

    @Test
    void tusJuegosVanAntesQueLosDeOtrosPerfiles() {
        // El perfil de otra persona se carga antes y con appids menores: con la misma prioridad irían primero
        String other = "76561198000000078";
        enrichment.enqueue(library(other, 1, 60, 2, 0, 5, 30), false);
        enrichment.enqueue(library(3, 0, 4, 60, 5, 10), true); // el 5 lo tenéis los dos

        enrichment.work();

        // Primero los tuyos, con su orden de siempre (los jugados, luego el backlog); después los del otro perfil
        assertThat(store.asked).containsExactly(4L, 5L, 3L, 1L, 2L);
    }

    @Test
    void siSteamLimitaSeParaYElJuegoEsperaSinContarComoFallo() {
        enrichment.enqueue(library(1, 60, 2, 30), true);
        store.errors.put(1L, new SteamRateLimitedException("Steam ha limitado las peticiones", 120));

        enrichment.work();

        assertThat(store.asked).containsExactly(1L); // tras el 429 no se pide el 2
        Game g = game(1);
        assertThat(g.getEnrichState()).isEqualTo(Game.ENRICH_PENDING);
        assertThat(g.getEnrichAttempts()).isZero();
        assertThat(g.getEnrichNextAt()).isAfter(Instant.now().plusSeconds(100));

        enrichment.work(); // sigue en pausa: no pide nada
        assertThat(store.asked).containsExactly(1L);
        assertThat(enrichment.progress(USER).pending()).isEqualTo(2);
    }

    @Test
    void alTercerFalloQuedaComoFallidoYElRestoSigue() {
        enrichment.enqueue(library(1, 60, 2, 30), true);
        store.errors.put(1L, new SteamUnavailableException("La tienda respondió 500"));

        for (int i = 0; i < EnrichmentService.MAX_ATTEMPTS; i++) {
            if (i > 0) change(1, g -> g.enrichPostponed(null)); // sin esperar los minutos entre reintentos
            enrichment.work();
        }

        Game g = game(1);
        assertThat(g.getEnrichState()).isEqualTo(Game.ENRICH_FAILED);
        assertThat(g.getEnrichError()).isEqualTo("La tienda respondió 500");
        assertThat(store.asked.stream().filter(id -> id == 1)).hasSize(EnrichmentService.MAX_ATTEMPTS);
        assertThat(enrichment.progress(USER)).isEqualTo(new EnrichmentDto(0, 1, 1, 0));

        // Al volver a cargar la biblioteca no se reintenta hasta que pase un día...
        enrichment.enqueue(owned.findBySteamid(USER), true);
        assertThat(game(1).getEnrichState()).isEqualTo(Game.ENRICH_FAILED);
        // ...y pasado ese tiempo, sí
        change(1, g2 -> g2.enrichFailed("viejo", Instant.now().minusSeconds(1), true));
        enrichment.enqueue(owned.findBySteamid(USER), true);
        assertThat(game(1).getEnrichState()).isEqualTo(Game.ENRICH_PENDING);
    }

    @Test
    void trasUnReinicioSigueConLoPendienteDeLaBase() {
        // Lo que dejó a medias el backend anterior: uno en cola y otro reservado cuya reserva ya ha caducado
        enrichment.enqueue(library(1, 60, 2, 30), true);
        jdbc.update("update game set enrich_next_at = ? where appid = 2",
                Timestamp.from(Instant.now().minusSeconds(1)));

        EnrichmentService afterRestart = new EnrichmentService(store, games, owned, tx, achievements); // nada en memoria
        afterRestart.work();

        assertThat(store.asked).containsExactlyInAnyOrder(1L, 2L);
        assertThat(afterRestart.progress(USER).done()).isEqualTo(2);
    }

    @Test
    void unJuegoReservadoPorOtroProcesoNoSeRepite() {
        enrichment.enqueue(library(1, 60), true);
        jdbc.update("update game set enrich_next_at = ? where appid = 1",
                Timestamp.from(Instant.now().plus(EnrichmentService.LEASE)));

        enrichment.work();

        assertThat(store.asked).isEmpty();
    }

    @Test
    void soloSeVuelvenAPedirLosDatosAntiguos() {
        enrichment.enqueue(library(1, 60, 2, 30), true);
        enrichment.work();
        store.asked.clear();
        change(1, g -> g.enriched(Instant.now().minus(EnrichmentService.STALE).minus(Duration.ofDays(1))));

        enrichment.enqueue(owned.findBySteamid(USER), true);
        enrichment.work();

        assertThat(store.asked).containsExactly(1L);
    }

    @Test
    void elProgresoEncolaLasBibliotecasQueNuncaSeHanEncolado() {
        library(1, 60, 2, 0); // guardada, pero sin pasar por la cola (cargada antes de existir el enriquecimiento)

        assertThat(enrichment.progress(USER).pending()).isEqualTo(2);
        enrichment.work();
        assertThat(enrichment.progress(USER).done()).isEqualTo(2);
    }

    @Test
    void soloSePreguntanLosLogrosDeJuegosConHorasYConLogros() {
        // 1: jugado y con logros · 2: sin jugar · 3: jugado, pero sin logros en la tienda
        List<OwnedGame> lib = library(1, 60, 2, 0, 3, 30);
        withStore(lib, Map.of(1L, 10, 2L, 10, 3L, 0));

        achievements.enqueue(USER, lib, AchievementProgress.PRIORITY_OWN);
        assertThat(enrichment.progress(USER).achievements()).isEqualTo(2);
        enrichment.work();

        assertThat(store.achievementsAsked).containsExactly(USER + "/1");
        assertThat(achievementsOf(USER, 1).getUnlocked()).isEqualTo(10);
        assertThat(achievementsOf(USER, 3).getTotal()).isZero(); // resuelto sin preguntar
        assertThat(progress.findById(new AchievementProgress.Key(USER, 2))).isEmpty();
        assertThat(enrichment.progress(USER).achievements()).isZero();
    }

    @Test
    void losLogrosSoloSeVuelvenAPedirSiHasJugadoMas() {
        List<OwnedGame> lib = library(1, 60);
        withStore(lib, Map.of(1L, 10));
        achievements.enqueue(USER, lib, AchievementProgress.PRIORITY_OWN);
        enrichment.work();

        achievements.enqueue(USER, owned.findBySteamid(USER), AchievementProgress.PRIORITY_OWN); // mismos minutos
        enrichment.work();
        assertThat(store.achievementsAsked).hasSize(1);

        achievements.enqueue(USER, library(1, 90), AchievementProgress.PRIORITY_OWN); // has jugado media hora más
        enrichment.work();
        assertThat(store.achievementsAsked).hasSize(2);
    }

    @Test
    void esperaALaFichaDeLaTiendaAntesDePreguntar() {
        List<OwnedGame> lib = library(1, 60);
        enrichment.enqueue(lib, true); // en la cola de la tienda: aún no se sabe si tiene logros
        achievements.enqueue(USER, lib, AchievementProgress.PRIORITY_OWN);
        store.errors.put(1L, new SteamRateLimitedException("Demasiadas peticiones", 60)); // la tienda no responde todavía

        enrichment.work();

        assertThat(store.achievementsAsked).isEmpty();
        assertThat(enrichment.progress(USER).achievements()).isEqualTo(1);
    }

    @Test
    void conUnPerfilPrivadoSeDejaDePreguntarPorTodosSusJuegos() {
        List<OwnedGame> lib = library(1, 60, 2, 30);
        withStore(lib, Map.of(1L, 10, 2L, 10));
        store.achievementErrors.put(1L, new PrivateProfileException("No puedo ver tus logros."));
        store.achievementErrors.put(2L, new PrivateProfileException("No puedo ver tus logros."));

        achievements.enqueue(USER, lib, AchievementProgress.PRIORITY_OWN);
        enrichment.work();

        assertThat(store.achievementsAsked).hasSize(1);
        assertThat(achievementsOf(USER, 1).getState()).isEqualTo(AchievementProgress.FAILED);
        assertThat(achievementsOf(USER, 2).getState()).isEqualTo(AchievementProgress.FAILED);
    }

    @Test
    void tusLogrosVanAntesQueLosDeTusAmigos() {
        String friend = "76561198000000078";
        List<OwnedGame> theirs = library(friend, 1, 60);
        List<OwnedGame> mine = library(2, 60);
        withStore(theirs, Map.of(1L, 10));
        withStore(mine, Map.of(2L, 10));

        achievements.enqueue(friend, theirs, AchievementProgress.PRIORITY_OTHER); // el amigo se encola antes...
        achievements.enqueue(USER, mine, AchievementProgress.PRIORITY_OWN);
        enrichment.work();

        assertThat(store.achievementsAsked).containsExactly(USER + "/2", friend + "/1"); // ...pero tú vas primero
    }
}

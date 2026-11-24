package io.github.lidtol.steambacklog.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.dto.EnrichmentDto;
import io.github.lidtol.steambacklog.exception.ApiException;
import io.github.lidtol.steambacklog.model.Game;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.model.Profile;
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

    /** Tienda de mentira: apunta qué juegos le piden y, para cada uno, puede fallar como se le diga. */
    static class Store implements SteamSource {
        final List<Long> asked = new CopyOnWriteArrayList<>();
        final Map<Long, RuntimeException> errors = new HashMap<>();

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
        @Override public Achievements achievements(String steamid, String appid) { return new Achievements(0, 0); }
        @Override public StoreInfo storeInfo(String appid) { return new StoreInfo(false, null, null); }
        @Override public List<String> tags(String appid) { return List.of(); }
        @Override public List<String> friends(String steamid) { return List.of(); }
        @Override public Optional<List<String>> knownTags(String appid) { return Optional.empty(); }
        @Override public Optional<Reviews> knownReviews(String appid) { return Optional.empty(); }
    }

    private Store store;
    private EnrichmentService enrichment;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("delete from owned_game");
        jdbc.update("delete from game");
        store = new Store();
        enrichment = new EnrichmentService(store, games, owned, tx);
    }

    /** Guarda una biblioteca (appid → minutos) como lo haría LibraryService y la devuelve. */
    private List<OwnedGame> library(long... appidAndMinutes) {
        profiles.saveAndFlush(new Profile(USER, Instant.now()));
        List<OwnedGame> list = new ArrayList<>();
        for (int i = 0; i < appidAndMinutes.length; i += 2) {
            list.add(new OwnedGame(USER, appidAndMinutes[i], "Juego " + appidAndMinutes[i], appidAndMinutes[i + 1], 0));
        }
        return owned.saveAll(list);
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
        enrichment.enqueue(library(data));

        enrichment.work(); // de 20 en 20
        enrichment.work();

        assertThat(store.asked).hasSize(33);
        assertThat(store.asked.subList(0, 30)).allMatch(id -> id <= 30); // los 30 más jugados
        assertThat(store.asked.subList(30, 32)).containsExactly(100L, 101L); // el backlog sin tocar
        assertThat(store.asked.get(32)).isEqualTo(31L); // jugado, pero fuera de los 30 primeros
        assertThat(enrichment.progress(USER)).isEqualTo(new EnrichmentDto(0, 33, 0));
        assertThat(game(100).getName()).isEqualTo("Juego 100"); // se crea con el nombre de la biblioteca
    }

    @Test
    void siSteamLimitaSeParaYElJuegoEsperaSinContarComoFallo() {
        enrichment.enqueue(library(1, 60, 2, 30));
        store.errors.put(1L, new ApiException(429, "Steam ha limitado las peticiones", 120));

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
        enrichment.enqueue(library(1, 60, 2, 30));
        store.errors.put(1L, new ApiException(502, "La tienda respondió 500"));

        for (int i = 0; i < EnrichmentService.MAX_ATTEMPTS; i++) {
            if (i > 0) change(1, g -> g.enrichPostponed(null)); // sin esperar los minutos entre reintentos
            enrichment.work();
        }

        Game g = game(1);
        assertThat(g.getEnrichState()).isEqualTo(Game.ENRICH_FAILED);
        assertThat(g.getEnrichError()).isEqualTo("La tienda respondió 500");
        assertThat(store.asked.stream().filter(id -> id == 1)).hasSize(EnrichmentService.MAX_ATTEMPTS);
        assertThat(enrichment.progress(USER)).isEqualTo(new EnrichmentDto(0, 1, 1));

        // Al volver a cargar la biblioteca no se reintenta hasta que pase un día...
        enrichment.enqueue(owned.findBySteamid(USER));
        assertThat(game(1).getEnrichState()).isEqualTo(Game.ENRICH_FAILED);
        // ...y pasado ese tiempo, sí
        change(1, g2 -> g2.enrichFailed("viejo", Instant.now().minusSeconds(1), true));
        enrichment.enqueue(owned.findBySteamid(USER));
        assertThat(game(1).getEnrichState()).isEqualTo(Game.ENRICH_PENDING);
    }

    @Test
    void trasUnReinicioSigueConLoPendienteDeLaBase() {
        // Lo que dejó a medias el backend anterior: uno en cola y otro reservado cuya reserva ya ha caducado
        enrichment.enqueue(library(1, 60, 2, 30));
        jdbc.update("update game set enrich_next_at = ? where appid = 2",
                Timestamp.from(Instant.now().minusSeconds(1)));

        EnrichmentService afterRestart = new EnrichmentService(store, games, owned, tx); // nada en memoria
        afterRestart.work();

        assertThat(store.asked).containsExactlyInAnyOrder(1L, 2L);
        assertThat(afterRestart.progress(USER).done()).isEqualTo(2);
    }

    @Test
    void unJuegoReservadoPorOtroProcesoNoSeRepite() {
        enrichment.enqueue(library(1, 60));
        jdbc.update("update game set enrich_next_at = ? where appid = 1",
                Timestamp.from(Instant.now().plus(EnrichmentService.LEASE)));

        enrichment.work();

        assertThat(store.asked).isEmpty();
    }

    @Test
    void soloSeVuelvenAPedirLosDatosAntiguos() {
        enrichment.enqueue(library(1, 60, 2, 30));
        enrichment.work();
        store.asked.clear();
        change(1, g -> g.enriched(Instant.now().minus(EnrichmentService.STALE).minus(Duration.ofDays(1))));

        enrichment.enqueue(owned.findBySteamid(USER));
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
}

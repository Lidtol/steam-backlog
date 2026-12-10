package io.github.lidtol.steambacklog.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.exception.SteamUnavailableException;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.model.Profile;
import io.github.lidtol.steambacklog.repository.AchievementProgressRepository;
import io.github.lidtol.steambacklog.repository.GameRepository;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import io.github.lidtol.steambacklog.steam.GameCatalog;
import io.github.lidtol.steambacklog.steam.SteamSource;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Antes de buscar perfiles parecidos se descargan las bibliotecas de tus amigos que falten o tengan más de una
 * semana ({@code refreshFriends}, que es privado: se prueba a través de {@link LibraryService#neighbors}). Con un
 * Steam de mentira que apunta a quién se le pide la biblioteca y una base de datos propia, para que los perfiles de
 * los demás tests no cuenten como vecinos.
 */
@SpringBootTest(properties = {
        "steam.api-key=",
        "spring.datasource.url=jdbc:h2:mem:friends_refresh;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.enrichment.initial-delay-ms=3600000"})
@ActiveProfiles("offline")
class FriendsRefreshTests {

    private static final String USER = "76561198000000500";
    private static final String FRESH = "76561198000000501";
    private static final String STALE = "76561198000000502";
    private static final String UNKNOWN = "76561198000000503";
    private static final String BROKEN = "76561198000000504";

    @Autowired
    ProfileRepository profiles;

    @Autowired
    OwnedGameRepository owned;

    @Autowired
    GameRepository games;

    @Autowired
    AchievementProgressRepository progress;

    @Autowired
    GameCatalog catalog;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    /** Steam de mentira: tus amigos son los que diga cada test, y todos tienen Portal 2 jugado (salvo BROKEN). */
    static class Steam implements SteamSource {
        List<String> friends = List.of();
        final List<String> asked = new CopyOnWriteArrayList<>();
        /** Cuántas descargas hay a la vez ahora mismo, y el máximo que se ha visto. */
        final AtomicInteger running = new AtomicInteger();
        final AtomicInteger maxRunning = new AtomicInteger();
        long delayMs = 0;

        @Override
        public Optional<List<Game>> ownedGames(String steamid) {
            asked.add(steamid);
            maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
            try {
                if (delayMs > 0) Thread.sleep(delayMs);
                if (steamid.equals(BROKEN)) throw new SteamUnavailableException("Steam respondió 500");
                return Optional.of(List.of(new Game(620, "Portal 2", 600, 0)));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            } finally {
                running.decrementAndGet();
            }
        }

        @Override public List<String> friends(String steamid) { return friends; }

        // Lo demás no lo usa la descarga de amigos
        @Override public Optional<String> resolveVanity(String vanity) { return Optional.empty(); }
        @Override public Optional<String> personaName(String steamid) { return Optional.empty(); }
        @Override public Achievements achievements(String steamid, String appid) { return new Achievements(0, 0); }
        @Override public StoreInfo storeInfo(String appid) { return new StoreInfo(false, null, null); }
        @Override public List<String> tags(String appid) { return List.of(); }
        @Override public Optional<List<String>> knownTags(String appid) { return Optional.empty(); }
        @Override public Optional<Reviews> knownReviews(String appid) { return Optional.empty(); }
        @Override public void enrich(String appid) {}
    }

    private Steam steam;
    private LibraryService library;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("delete from achievement_progress");
        jdbc.update("delete from owned_game");
        jdbc.update("delete from profile");
        steam = new Steam();
        AchievementService achievements = new AchievementService(progress, games, steam, tx);
        EnrichmentService enrichment = new EnrichmentService(steam, games, owned, tx, achievements);
        library = new LibraryService(steam, profiles, owned, tx, enrichment, achievements, catalog);
    }

    private void profile(String steamid, Duration age) {
        profiles.saveAndFlush(new Profile(steamid, Instant.now().minus(age)));
    }

    @Test
    void soloSeDescarganLosAmigosQueFaltanOEstanCaducados() {
        profile(FRESH, Duration.ofDays(1));
        profile(STALE, LibraryService.FRESH.plusHours(1));
        steam.friends = List.of(FRESH, STALE, UNKNOWN);

        library.neighbors(USER, List.of(), 1);

        assertThat(steam.asked).containsExactlyInAnyOrder(STALE, UNKNOWN);
        assertThat(owned.findBySteamid(UNKNOWN)).extracting(OwnedGame::getAppid).containsExactly(620L);
        // la del caducado se ha renovado: no se volverá a pedir en otra semana
        assertThat(profiles.findById(STALE).orElseThrow().getLibraryAt()).isAfter(Instant.now().minusSeconds(60));
    }

    /** Lo que se acaba de descargar ya sirve como vecino en la misma consulta. */
    @Test
    void losAmigosDescargadosSalenComoVecinos() {
        steam.friends = List.of(UNKNOWN);

        var neighbors = library.neighbors(USER, List.of(620L), 1);

        assertThat(neighbors).containsOnlyKeys(UNKNOWN);
        assertThat(neighbors.get(UNKNOWN)).extracting(OwnedGame::getAppid).containsExactly(620L);
    }

    @Test
    void unAmigoQueFallaNoImpideDescargarALosDemas() {
        steam.friends = List.of(BROKEN, UNKNOWN);

        var neighbors = library.neighbors(USER, List.of(620L), 1);

        assertThat(steam.asked).containsExactlyInAnyOrder(BROKEN, UNKNOWN);
        assertThat(neighbors).containsOnlyKeys(UNKNOWN);
        assertThat(profiles.findById(BROKEN)).isEmpty(); // no se anota: se volverá a intentar la próxima vez
    }

    @Test
    void comoMuchoSeDescarganMaxFriendsAmigos() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i <= LibraryService.MAX_FRIENDS; i++) many.add(String.valueOf(76561198000001000L + i));
        steam.friends = many;

        library.neighbors(USER, List.of(), 1);

        assertThat(steam.asked).hasSize(LibraryService.MAX_FRIENDS).doesNotContain(many.getLast());
    }

    /** Se descargan en paralelo, pero no más de 6 a la vez para no saturar la API de Steam. */
    @Test
    void lasDescargasVanEnParaleloConUnTope() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 18; i++) many.add(String.valueOf(76561198000002000L + i));
        steam.friends = many;
        steam.delayMs = 100;

        library.neighbors(USER, List.of(), 1);

        assertThat(Set.copyOf(steam.asked)).hasSize(18);
        assertThat(steam.maxRunning.get()).isBetween(2, 6);
    }

    /** Sin amigos (o con la lista privada) no se pide ninguna biblioteca. */
    @Test
    void sinAmigosNoSePideNada() {
        assertThat(library.neighbors(USER, List.of(620L), 1)).isEmpty();
        assertThat(steam.asked).isEmpty();
    }
}

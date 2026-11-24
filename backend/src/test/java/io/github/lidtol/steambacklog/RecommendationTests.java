package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.lidtol.steambacklog.controller.RecommendationController;
import io.github.lidtol.steambacklog.controller.StateController;
import io.github.lidtol.steambacklog.controller.SteamController;
import io.github.lidtol.steambacklog.dto.DuelBody;
import io.github.lidtol.steambacklog.dto.StateDto;
import io.github.lidtol.steambacklog.dto.StatusBody;
import io.github.lidtol.steambacklog.exception.ApiException;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.recommend.SimilarScorer;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.service.EnrichmentService;
import io.github.lidtol.steambacklog.steam.GameCatalog;
import io.github.lidtol.steambacklog.steam.SteamSource;
import io.github.lidtol.steambacklog.steam.SteamSource.StoreInfo;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Estados, duelos y recomendaciones con el Steam falso y la base de datos en memoria del perfil offline. Se llama a
 * los controladores directamente con el SteamID que pondría la sesión; la seguridad se prueba en SecurityTests.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
class RecommendationTests {

    private static final String MEOW = "76561198000000001";
    private static final String NUEVO = "76561198000000005";
    private static final String PRIVADO = "76561198000000004";
    private static final String PIXEL = "76561198000000006";

    @Autowired
    StateController state;

    @Autowired
    RecommendationController recommendations;

    @Autowired
    OwnedGameRepository owned;

    @Autowired
    SteamController api;

    @Autowired
    EnrichmentService enrichment;

    @Autowired
    GameCatalog catalog;

    @Test
    void guardaEstadosYDuelos() {
        String user = "76561198000000099";
        state.setStatus(user, "620", new StatusBody("pasado"));
        state.setStatus(user, "620", new StatusBody("abandonado")); // se actualiza, no se duplica
        state.setStatus(user, "413150", new StatusBody("jugando"));
        state.setStatus(user, "413150", new StatusBody("")); // vacío: se borra
        state.saveDuel(user, new DuelBody(620, 413150, 620));
        assertThat(state.state(user)).isEqualTo(new StateDto(Map.of(620L, "abandonado"), Map.of("620|413150", 620L)));

        assertThatThrownBy(() -> state.setStatus(user, "620", new StatusBody("regular")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(400));
        assertThatThrownBy(() -> state.saveDuel(user, new DuelBody(1, 2, 3))).isInstanceOf(ApiException.class);
    }

    @Test
    void alMezclarConLoDelNavegadorGanaElServidor() {
        String user = "76561198000000098";
        state.setStatus(user, "1", new StatusBody("pasado"));
        StateDto merged = state.merge(user, new StateDto(
                Map.of(1L, "abandonado", 2L, "jugando", 3L, "inventado"),
                Map.of("1|2", 2L, "5|4", 5L, "7|8", 9L))); // los dos últimos no son válidos
        assertThat(merged).isEqualTo(new StateDto(Map.of(1L, "pasado", 2L, "jugando"), Map.of("1|2", 2L)));
    }

    @Test
    void cargarUnaBibliotecaLaGuardaEnLaBaseDeDatos() {
        api.games(NUEVO, NUEVO);
        assertThat(owned.findBySteamid(NUEVO)).hasSize(2);
    }

    @Test
    void ordenaElBacklogPorAfinidad() {
        api.games(MEOW, MEOW);
        EnrichmentWait.untilDone(enrichment, MEOW); // las etiquetas llegan en segundo plano
        List<Scored> out = recommendations.backlog(MEOW, 0, false);
        List<Long> ids = out.stream().map(Scored::appid).toList();
        // Hades II se parece a Hades (120 h) y Monster Train a Slay the Spire y Balatro; Portal 2 no se parece a nada
        assertThat(ids.indexOf(1145350L)).isLessThan(ids.indexOf(620L));
        assertThat(ids.indexOf(1102190L)).isLessThan(ids.indexOf(620L));
        assertThat(out.get(ids.indexOf(1145350L)).reasons()).contains("Roguelike");
    }

    @Test
    void recomiendaJuegosDePerfilesParecidos() {
        var result = recommendations.similar(MEOW);
        assertThat(result.neighbors()).isPositive();
        List<Long> ids = result.games().stream().map(SimilarScorer.Suggestion::appid).toList();
        List<Long> mine = api.games(MEOW, MEOW).stream().map(SteamSource.Game::appid).toList();
        assertThat(ids).isNotEmpty().doesNotContainAnyElementsOf(mine);
        // PixelRogue (el más parecido) le ha echado 300 h a Isaac
        assertThat(ids.subList(0, 5)).contains(250900L);
    }

    /**
     * Las recomendaciones dicen a qué juegos tuyos se parecen. Los recomendados que solo tienen amigos llegan sin
     * etiquetas, así que la primera consulta los pone en la cola y, cuando se enriquecen, ya salen con explicación.
     */
    @Test
    void explicaPorQueRecomiendaCadaJuego() {
        api.games(MEOW, MEOW);
        EnrichmentWait.untilDone(enrichment, MEOW);
        recommendations.similar(MEOW);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(() ->
                recommendations.similar(MEOW).games().stream().filter(g -> g.appid() == 250900L)
                        .anyMatch(g -> !g.because().isEmpty()));
        List<String> mine = owned.findBySteamid(MEOW).stream().map(g -> g.getName()).toList();
        SimilarScorer.Suggestion isaac = recommendations.similar(MEOW).games().stream()
                .filter(g -> g.appid() == 250900L).findFirst().orElseThrow();
        assertThat(isaac.because()).hasSizeBetween(1, 2).isSubsetOf(mine);
    }

    @Test
    void soloSeCarganLosPerfilesQueCompartenJuegosJugados() {
        recommendations.similar(MEOW); // descarga a sus amigos
        List<Long> played = owned.findBySteamid(MEOW).stream().filter(g -> g.getMinutes() > 0).map(g -> g.getAppid()).toList();
        // PixelRogue comparte 6 juegos jugados, CozyCorner 5 y MetroidMaker 3; SoulsEnjoyer y CoopSquad, solo 1
        assertThat(owned.sharingPlayed(MEOW, played, 2))
                .contains(PIXEL, "76561198000000007", "76561198000000008")
                .doesNotContain(MEOW, "76561198000000002", "76561198000000003");
    }

    @Test
    void elAbandonoDeUnVecinoNoCuentaComoRecomendacion() {
        assertThat(ids(recommendations.similar(MEOW))).contains(250900L);
        // PixelRogue, el único que tiene Isaac, lo marca como abandonado en la app
        state.setStatus(PIXEL, "250900", new StatusBody("abandonado"));
        try {
            assertThat(ids(recommendations.similar(MEOW))).doesNotContain(250900L);
        } finally {
            state.setStatus(PIXEL, "250900", new StatusBody(""));
        }
    }

    @Test
    void loQueLaTiendaNoDiceQueSeaUnJuegoSeSabe() {
        catalog.saveStore(999001, new StoreInfo(true, false, ""), "Banda sonora", null, "music", null);
        catalog.saveStore(999002, new StoreInfo(true, false, ""), "Un juego", null, "game", null);
        assertThat(catalog.notGames(List.of(999001L, 999002L, 999003L))).containsExactly(999001L);
    }

    private static List<Long> ids(SimilarScorer.Result result) {
        return result.games().stream().map(SimilarScorer.Suggestion::appid).toList();
    }

    @Test
    void perfilPrivadoSinRecomendaciones() {
        assertThatThrownBy(() -> recommendations.similar(PRIVADO))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(403));
    }
}

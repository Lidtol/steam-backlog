package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import io.github.lidtol.steambacklog.steam.SteamSource;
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

    @Test
    void perfilPrivadoSinRecomendaciones() {
        assertThatThrownBy(() -> recommendations.similar(PRIVADO))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(403));
    }
}

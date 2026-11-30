package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.lidtol.steambacklog.controller.SteamController;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.service.EnrichmentService;
import io.github.lidtol.steambacklog.service.RecommendationService;
import io.github.lidtol.steambacklog.steam.GameCatalog;
import io.github.lidtol.steambacklog.steam.SteamSource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Enriquecimiento automático de punta a punta, con el Steam falso: se carga una biblioteca y, sin pedir nada más, el
 * proceso en segundo plano rellena etiquetas y reseñas hasta que la recomendación tiene afinidad.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
@AutoConfigureMockMvc
class EnrichmentTests {

    private static final String SOULS = "76561198000000002";
    private static final String COOP = "76561198000000003";

    @Autowired
    SteamController api;

    @Autowired
    EnrichmentService enrichment;

    @Autowired
    RecommendationService recommendations;

    @Autowired
    SteamSource steam;

    @Autowired
    GameCatalog catalog;

    @Autowired
    NamedParameterJdbcTemplate jdbc;

    @Autowired
    MockMvc mvc;

    private static UsernamePasswordAuthenticationToken as(String steamid) {
        return UsernamePasswordAuthenticationToken.authenticated(steamid, null, List.of());
    }

    @Test
    void alCargarUnaBibliotecaSeRellenanSolasEtiquetasYResenas() {
        List<Long> appids = steam.ownedGames(SOULS).orElseThrow().stream().map(SteamSource.Game::appid).toList();
        // Se empieza sin nada de la tienda (la base H2 se comparte con otros tests que pueden haberlos pedido)
        jdbc.update("delete from game where appid in (:ids)", Map.of("ids", appids));
        assertThat(appids).allMatch(id -> catalog.tags(id).isEmpty());

        api.games(SOULS, SOULS); // solo cargar la biblioteca, como hace el navegador

        EnrichmentWait.untilDone(enrichment, SOULS);
        assertThat(enrichment.progress(SOULS).done()).isEqualTo(appids.size());
        assertThat(appids).allMatch(id -> catalog.tags(id).isPresent());
        assertThat(catalog.reviews(appids.getFirst())).isPresent();
        List<Scored> scored = recommendations.backlog(SOULS, 0, false);
        assertThat(scored).isNotEmpty().anyMatch(s -> s.affinity() > 0);
    }

    @Test
    void elProgresoYLasEtiquetasSonDeLaBibliotecaDeLaSesion() throws Exception {
        api.games(COOP, COOP);
        EnrichmentWait.untilDone(enrichment, COOP);

        mvc.perform(get("/api/library/enrichment").with(authentication(as(COOP))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pending").value(0))
                .andExpect(jsonPath("$.done").isNumber())
                .andExpect(jsonPath("$.failed").value(0));
        // Counter-Strike 2 (730) lo tiene CoopSquad: sale con sus etiquetas y como juego sin final
        mvc.perform(get("/api/library/catalog").with(authentication(as(COOP))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.730.tags").isNotEmpty())
                .andExpect(jsonPath("$.730.store.endless").value(true));
    }

    @Test
    void sinSesionNoHayProgreso() throws Exception {
        mvc.perform(get("/api/library/enrichment")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/library/catalog")).andExpect(status().isUnauthorized());
    }
}

package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.lidtol.steambacklog.controller.SteamController;
import io.github.lidtol.steambacklog.dto.GameStateDto;
import io.github.lidtol.steambacklog.dto.LibraryStatusDto;
import io.github.lidtol.steambacklog.dto.StateDto;
import io.github.lidtol.steambacklog.dto.StatsResponse;
import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.service.EnrichmentService;
import io.github.lidtol.steambacklog.service.RecommendationService;
import io.github.lidtol.steambacklog.service.StateService;
import io.github.lidtol.steambacklog.service.StatsService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Logros en el servidor, con el Steam falso: en él, los juegos con 100 h o más salen con todos los logros. MeowTester
 * tiene así Hades (120 h) y Stardew Valley (200 h), y ninguno de los dos es un juego sin final.
 * <p>
 * Usa su propia base de datos en memoria y, con ella, su propio contexto de Spring: {@code csrf()} de
 * spring-security-test cambia el filtro CSRF del contexto, y compartido rompería lo que comprueba SecurityTests.
 */
@SpringBootTest(properties = {
        "steam.api-key=",
        "spring.datasource.url=jdbc:h2:mem:achievements;MODE=MySQL;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("offline")
@AutoConfigureMockMvc
class AchievementTests {

    private static final String MEOW = "76561198000000001";
    private static final String COOP = "76561198000000003";
    private static final long HADES = 1145360, STARDEW = 413150, CELESTE = 504230, CS2 = 730;

    @Autowired
    SteamController api;

    @Autowired
    EnrichmentService enrichment;

    @Autowired
    RecommendationService recommendations;

    @Autowired
    StateService state;

    @Autowired
    StatsService stats;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MockMvc mvc;

    private static UsernamePasswordAuthenticationToken as(String steamid) {
        return UsernamePasswordAuthenticationToken.authenticated(steamid, null, List.of());
    }

    @BeforeEach
    void sinEstadosManuales() {
        // entre un test y otro: aquí el estado tiene que salir de horas y logros
        jdbc.update("delete from game_status where steamid in (?, ?)", MEOW, COOP);
        jdbc.update("delete from endless_dismissed where steamid in (?, ?)", MEOW, COOP);
    }

    @Test
    void unJuegoConTodosLosLogrosNoEsCandidato() {
        api.games(MEOW, MEOW);
        EnrichmentWait.untilDone(enrichment, MEOW);

        List<Long> candidates = recommendations.backlog(MEOW, 0, false).stream().map(Scored::appid).toList();
        assertThat(candidates).isNotEmpty().doesNotContain(HADES, STARDEW);
    }

    @Test
    void losLogrosSeConsultanSolosAlCargarLaBiblioteca() {
        api.games(MEOW, MEOW);
        EnrichmentWait.untilDone(enrichment, MEOW);

        LibraryStatusDto lib = api.status(MEOW);
        assertThat(lib.pending()).isZero();
        assertThat(lib.games().get(HADES)).isEqualTo(new GameStateDto(Status.PASADO, 35, 35));
        assertThat(lib.games().get(CELESTE).status()).isEqualTo(Status.PENDIENTE); // 15 h: logros a medias
        assertThat(lib.games().get(CELESTE).unlocked()).isLessThan(lib.games().get(CELESTE).total());
        assertThat(lib.games().get(620L)).isEqualTo(new GameStateDto(Status.SIN_TOCAR, null, null)); // sin jugar: no se pregunta
    }

    /**
     * El frontend cuenta sus "pasados" con lo que le da /api/games/status y, encima, los estados elegidos a mano
     * (backlog.ts). Aquí se cuenta igual y tiene que salir lo mismo que en la foto diaria que guarda el servidor.
     */
    @Test
    void elFrontYElBackCuentanLosMismosPasados() throws Exception {
        api.games(MEOW, MEOW);
        EnrichmentWait.untilDone(enrichment, MEOW);
        state.setStatus(MEOW, HADES, "abandonado"); // a mano: gana a los logros
        state.setStatus(MEOW, CELESTE, "pasado");

        Map<Long, String> manual = state.state(MEOW).status();
        long frontend = api.status(MEOW).games().entrySet().stream()
                .map(e -> manual.getOrDefault(e.getKey(), e.getValue().status().value())) // como el frontend: en texto
                .filter("pasado"::equals)
                .count();

        mvc.perform(put("/api/stats/today").with(authentication(as(MEOW))).with(csrf()))
                .andExpect(status().isNoContent());
        StatsResponse.Day today = stats.stats(MEOW).history().getLast();
        assertThat(frontend).isEqualTo(2); // Stardew por logros y Celeste a mano
        assertThat(today.counts().get("pasado")).isEqualTo((int) frontend);
        assertThat(today.counts().get("abandonado")).isEqualTo(1);
    }

    @Test
    void seVenLosLogrosDeOtroPerfilPeroNoSusEstadosManuales() throws Exception {
        api.games(COOP, COOP);
        EnrichmentWait.untilDone(enrichment, COOP);
        state.setStatus(COOP, CS2, "abandonado");

        // sin sesión, como cuando miras la biblioteca de un amigo
        mvc.perform(get("/api/games/status").param("steamid", COOP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pending").value(0))
                .andExpect(jsonPath("$.games['730'].status").value("pendiente")) // su "abandonado" es privado
                .andExpect(jsonPath("$.games['730'].total").isNumber());
        mvc.perform(get("/api/games/status").param("steamid", "abc")).andExpect(status().isBadRequest());
    }

    @Test
    void descartarQueNoTieneFinalLoDejaContarComoPasado() throws Exception {
        // Counter-Strike 2 es "sin final": con todos los logros sigue sin contar como pasado...
        api.games(COOP, COOP);
        EnrichmentWait.untilDone(enrichment, COOP);
        jdbc.update("update achievement_progress set unlocked = total where steamid = ? and appid = ?", COOP, CS2);
        assertThat(api.status(COOP).games().get(CS2).status()).isEqualTo(Status.PENDIENTE);

        // ...hasta que el usuario dice que sí tiene final
        mvc.perform(put("/api/dismissed").param("appid", "730").with(authentication(as(COOP))).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(api.status(COOP).games().get(CS2).status()).isEqualTo(Status.PASADO);
        assertThat(state.state(COOP).dismissed()).containsExactly(CS2);
        mvc.perform(put("/api/dismissed").param("appid", "730").with(csrf())).andExpect(status().isUnauthorized());
    }

    @Test
    void lasSugerenciasDescartadasEnElNavegadorSeSuben() {
        StateDto after = state.merge(COOP, new StateDto(Map.of(), Map.of(), List.of(CS2, CS2)));
        assertThat(after.dismissed()).containsExactly(CS2);
    }
}

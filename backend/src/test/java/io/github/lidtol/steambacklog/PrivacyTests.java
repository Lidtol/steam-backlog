package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.lidtol.steambacklog.service.PrivacyService;
import io.github.lidtol.steambacklog.service.StateService;
import io.github.lidtol.steambacklog.service.StatsService;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import jakarta.servlet.http.Cookie;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Borrar tu cuenta con todos sus datos y la limpieza diaria de los perfiles de terceros. */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
@AutoConfigureMockMvc
class PrivacyTests {

    /** Un perfil solo para estos tests: los de prueba del Steam falso los usan otros tests y no se pueden borrar. */
    private static final String ME = "76561198000000999";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StateService state;

    @Autowired
    StatsService stats;

    @Autowired
    PrivacyService privacy;

    private static UsernamePasswordAuthenticationToken as(String steamid) {
        return UsernamePasswordAuthenticationToken.authenticated(steamid, null, List.of());
    }

    /**
     * El token CSRF de verdad, como lo usa Angular: la cookie XSRF-TOKEN y la cabecera X-XSRF-TOKEN. No se usa
     * {@code csrf()} de spring-security-test porque cambia el repositorio de tokens del filtro, que es el mismo para
     * todas las clases de test con este contexto, y SecurityTests dejaría de recibir la cookie.
     */
    private RequestPostProcessor xsrf() throws Exception {
        Cookie cookie = mvc.perform(get("/api/auth/me")).andReturn().getResponse().getCookie("XSRF-TOKEN");
        return request -> {
            request.setCookies(cookie);
            request.addHeader("X-XSRF-TOKEN", cookie.getValue());
            return request;
        };
    }

    /** Todas las tablas con columna steamid, también las que se añadan en el futuro. */
    private List<String> tablesWithSteamid() {
        return jdbc.queryForList("""
                select table_name from information_schema.columns
                where lower(column_name) = 'steamid' and lower(table_schema) <> 'information_schema'
                """, String.class);
    }

    private int rowsOf(String steamid) {
        int total = 0;
        for (String table : tablesWithSteamid()) {
            total += jdbc.queryForObject("select count(*) from " + table + " where steamid = ?", Integer.class, steamid);
        }
        return total;
    }

    private boolean exists(String steamid) {
        return jdbc.queryForObject("select count(*) from profile where steamid = ?", Integer.class, steamid) > 0;
    }

    @Test
    void borrarMiCuentaNoDejaNingunaFilaConMiSteamid() throws Exception {
        // algo en cada tabla: el perfil, la biblioteca y los logros los pondría la descarga de Steam, el resto la app
        // (que solo guarda estados y duelos de juegos de la biblioteca: por eso va primero)
        jdbc.update("insert into profile (steamid) values (?)", ME);
        jdbc.update("insert into owned_game (steamid, appid, name, minutes) values (?, 620, 'Portal 2', 90)", ME);
        jdbc.update("insert into owned_game (steamid, appid, name, minutes) values (?, 413150, 'Stardew Valley', 0)", ME);
        state.setStatus(ME, 620, "jugando");
        jdbc.update("""
                insert into achievement_progress (steamid, appid, minutes, state, priority, updated_at)
                values (?, 620, 90, 'pending', 0, current_timestamp)""", ME);
        state.saveDuel(ME, 620, 413150, 620);
        state.dismissEndless(ME, 620);
        jdbc.update("insert into game_feedback (steamid, appid, opinion) values (?, 1145350, -1)", ME);
        stats.saveToday(ME);
        jdbc.update("insert into challenge (steamid, challenge_month, kind, target) values (?, '2026-03', 'pasar', 3)", ME);
        for (String table : tablesWithSteamid()) {
            assertThat(jdbc.queryForObject("select count(*) from " + table + " where steamid = ?", Integer.class, ME))
                    .as(table).isPositive();
        }

        MockHttpSession session = new MockHttpSession();
        mvc.perform(delete("/api/me").session(session).with(authentication(as(ME))).with(xsrf()))
                .andExpect(status().isNoContent());

        assertThat(rowsOf(ME)).isZero();
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void borrarLaCuentaPideSesionYTokenCsrf() throws Exception {
        mvc.perform(delete("/api/me").with(xsrf())).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/me").with(authentication(as(ME)))).andExpect(status().isForbidden());
        // sin el método correcto no se borra nada por accidente
        mvc.perform(get("/api/me").with(authentication(as(ME)))).andExpect(status().is4xxClientError());
    }

    @Test
    void laLimpiezaBorraSoloLosPerfilesDeTercerosQueNadieConsulta() {
        Instant now = Instant.now();
        String viejo = "76561198000000901";       // nadie lo consulta desde hace 40 días
        String reciente = "76561198000000902";    // consultado hace 5 días
        String usuario = "76561198000000903";     // biblioteca antigua, pero ha iniciado sesión
        String sinBiblioteca = "76561198000000904"; // nunca se descargó ni inició sesión
        insertProfile(viejo, now.minus(Duration.ofDays(40)), null);
        insertProfile(reciente, now.minus(Duration.ofDays(5)), null);
        insertProfile(usuario, now.minus(Duration.ofDays(400)), now.minus(Duration.ofDays(200)));
        insertProfile(sinBiblioteca, null, null);
        jdbc.update("insert into owned_game (steamid, appid, name, minutes) values (?, 620, 'Portal 2', 90)", viejo);

        int deleted = privacy.purge(now);

        assertThat(deleted).isGreaterThanOrEqualTo(2);
        assertThat(exists(viejo)).isFalse();
        assertThat(rowsOf(viejo)).isZero(); // con su biblioteca
        assertThat(exists(sinBiblioteca)).isFalse();
        assertThat(exists(reciente)).isTrue();
        assertThat(exists(usuario)).isTrue();
    }

    private void insertProfile(String steamid, Instant libraryAt, Instant lastLoginAt) {
        jdbc.update("insert into profile (steamid, library_at, last_login_at) values (?, ?, ?)", steamid,
                libraryAt == null ? null : Timestamp.from(libraryAt),
                lastLoginAt == null ? null : Timestamp.from(lastLoginAt));
    }
}

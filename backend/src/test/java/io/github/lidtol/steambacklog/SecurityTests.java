package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Inicio de sesión (con el Steam falso), rutas protegidas y CSRF, a través de los filtros de Spring Security. */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
@AutoConfigureMockMvc
class SecurityTests {

    private static final String MEOW = "76561198000000001";
    private static final String COOP = "76561198000000003";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private static UsernamePasswordAuthenticationToken as(String steamid) {
        return UsernamePasswordAuthenticationToken.authenticated(steamid, null, List.of());
    }

    @Test
    void loPublicoNoPideSesion() throws Exception {
        mvc.perform(get("/api/games").param("steamid", MEOW)).andExpect(status().isOk());
        mvc.perform(get("/api/resolve").param("q", "meowtester")).andExpect(jsonPath("$.steamid").value(MEOW));
        mvc.perform(get("/api/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.steamid").value(nullValue()))
                .andExpect(cookie().exists("XSRF-TOKEN")); // Angular lo necesita antes del primer POST
    }

    /**
     * Cerrado por defecto: una ruta de /api que no está en la lista de públicas pide sesión aunque nadie se haya
     * acordado de protegerla. Sin sesión ni siquiera se sabe si existe (401, no 404). Fuera de /api (el Angular y sus
     * rutas) todo sigue siendo público.
     */
    @Test
    void loQueNoSeNombraComoPublicoEnLaApiPideSesion() throws Exception {
        mvc.perform(get("/api/endpoint-nuevo-sin-proteger"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", containsString("Inicia sesión")));
        mvc.perform(get("/api/library/catalog")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/endpoint-nuevo-sin-proteger").with(authentication(as(MEOW)))).andExpect(status().isNotFound());
        mvc.perform(get("/biblioteca")).andExpect(status().isOk());
    }

    @Test
    void sinSesionNoSePuedeVerNiCambiarElEstado() throws Exception {
        mvc.perform(get("/api/state"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", containsString("Inicia sesión")));
        mvc.perform(put("/api/status").param("appid", "620").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"pasado\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/recommendations/backlog")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/stats")).andExpect(status().isUnauthorized());
    }

    @Test
    void sinTokenCsrfSeRechazanLosCambios() throws Exception {
        mvc.perform(put("/api/status").param("appid", "620").with(authentication(as(COOP)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"pasado\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", containsString("token")));
    }

    @Test
    void cadaUnoSoloTocaLoSuyo() throws Exception {
        mvc.perform(get("/api/games").param("steamid", COOP)).andExpect(status().isOk()); // tiene Counter-Strike 2
        mvc.perform(put("/api/status").param("appid", "730").with(authentication(as(COOP))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"sin_final\"}"))
                .andExpect(status().isOk());
        // el parámetro steamid ya no existe: aunque se mande, se usa el de la sesión
        mvc.perform(get("/api/state").param("steamid", COOP).with(authentication(as(MEOW))))
                .andExpect(jsonPath("$.status['730']").doesNotExist());
        mvc.perform(get("/api/state").with(authentication(as(COOP))))
                .andExpect(jsonPath("$.status['730']").value("sin_final"));
    }

    @Test
    void inicioDeSesionCompletoConElSteamFalso() throws Exception {
        MockHttpSession session = new MockHttpSession();
        // 1. La app manda a "Steam" (en offline, la página de cuentas de prueba)
        String steamPage = mvc.perform(get("/api/auth/login").session(session))
                .andExpect(status().isFound())
                .andReturn().getResponse().getRedirectedUrl();
        assertThat(steamPage).startsWith("http://localhost/api/auth/offline?return_to=");

        // 2. Se elige la cuenta meowtester
        String html = mvc.perform(get(URI.create(steamPage)).session(session))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String link = link(html, "meowtester");

        // 3. Vuelta a la app: sesión iniciada con un identificador de sesión nuevo
        String before = session.getId();
        mvc.perform(get(URI.create(link)).session(session))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "http://localhost/"));
        assertThat(session.getId()).isNotEqualTo(before);
        mvc.perform(get("/api/auth/me").session(session))
                .andExpect(jsonPath("$.steamid").value(MEOW))
                .andExpect(jsonPath("$.name").value("meowtester"));
        mvc.perform(get("/api/state").session(session)).andExpect(status().isOk());
        // se anota el inicio de sesión: con eso la limpieza de perfiles de terceros ya no lo borra
        assertThat(jdbc.queryForObject("select last_login_at from profile where steamid = ?", Object.class, MEOW))
                .isNotNull();

        // 4. La misma respuesta de Steam no vale dos veces (el state ya se ha gastado)
        mvc.perform(get(URI.create(link)).session(session))
                .andExpect(header().string("Location", "http://localhost/?login=caducado"));

        // 5. Cerrar sesión
        mvc.perform(post("/api/auth/logout").session(session).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/state").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void noSeAceptaUnaRespuestaFalsificada() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String steamPage = mvc.perform(get("/api/auth/login").session(session)).andReturn().getResponse().getRedirectedUrl();
        String html = mvc.perform(get(URI.create(steamPage)).session(session)).andReturn().getResponse().getContentAsString();
        // se cambia el SteamID de la respuesta por el de una cuenta que no existe
        String forged = link(html, "meowtester").replace(MEOW, "76561198000000099");
        mvc.perform(get(URI.create(forged)).session(session))
                .andExpect(header().string("Location", "http://localhost/?login=fallido"));
        mvc.perform(get("/api/auth/me").session(session)).andExpect(jsonPath("$.steamid").value(nullValue()));
    }

    @Test
    void laPaginaFalsaSoloVuelveALaApp() throws Exception {
        mvc.perform(get("/api/auth/offline").param("return_to", "https://evil.example/?x=1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void documentacionDeLaApi() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Steam Backlog API"))
                .andExpect(jsonPath("$.paths['/api/stats']").exists())
                .andExpect(jsonPath("$.paths['/api/auth/offline']").doesNotExist());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    /** El enlace de la cuenta {@code vanity} en la página de inicio de sesión falsa. */
    private static String link(String html, String vanity) {
        Matcher m = Pattern.compile("<a href=\"([^\"]+)\">" + vanity + "</a>").matcher(html);
        assertThat(m.find()).as("enlace de " + vanity).isTrue();
        return m.group(1).replace("&amp;", "&");
    }
}

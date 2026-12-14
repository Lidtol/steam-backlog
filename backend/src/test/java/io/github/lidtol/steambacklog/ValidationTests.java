package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.lidtol.steambacklog.model.Status;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Lo que llega del navegador se valida con anotaciones (Bean Validation) y, si no vale, sale un 400 con el mismo
 * { "error": "..." } en español que el resto de errores.
 */
@SpringBootTest(properties = {"steam.api-key=", "app.rate-limit.steam.capacity=1000"}) // muchas peticiones seguidas
@ActiveProfiles("offline")
@AutoConfigureMockMvc
class ValidationTests {

    private static final String MEOW = "76561198000000001";
    private static final String NUEVO = "76561198000000005";
    private static final String STEAMID_MAL = "steamid no válido: deben ser 17 dígitos.";
    private static final String APPID_MAL = "appid no válido: debe ser numérico.";
    private static final String SIN_BIBLIOTECA = "Carga tu biblioteca antes de guardar cambios.";
    private static final String NO_ES_TUYO = "Ese juego no está en tu biblioteca.";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private static UsernamePasswordAuthenticationToken as(String steamid) {
        return UsernamePasswordAuthenticationToken.authenticated(steamid, null, List.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/games", "/api/games/status", "/api/durations"})
    void unSteamidMalFormadoDaUn400(String path) throws Exception {
        for (String steamid : List.of("", "abc", "7656119800000000", "765611980000000011")) {
            mvc.perform(get(path).param("steamid", steamid))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value(STEAMID_MAL));
        }
    }

    @Test
    void sinSteamidTambienSeExplica() throws Exception {
        mvc.perform(get("/api/games")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(STEAMID_MAL));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/storeinfo", "/api/tags", "/api/achievements"})
    void unAppidMalFormadoDaUn400(String path) throws Exception {
        for (String appid : List.of("", "abc", "-1", "12345678901")) {
            mvc.perform(get(path).param("steamid", MEOW).param("appid", appid))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value(APPID_MAL));
        }
    }

    @Test
    void enLosLogrosSeCompruebaTambienElSteamid() throws Exception {
        mvc.perform(get("/api/achievements").param("steamid", "abc").param("appid", "620"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(STEAMID_MAL));
    }

    @Test
    void cambiarElEstadoODescartarConUnAppidMalFormadoDaUn400() throws Exception {
        mvc.perform(put("/api/status").param("appid", "abc").with(authentication(as(MEOW))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"pasado\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(APPID_MAL));
        mvc.perform(put("/api/dismissed").param("appid", "-5").with(authentication(as(MEOW))).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(APPID_MAL));
    }

    /** Comparar: el SteamID se valida como en el resto de la API, y compararte contigo mismo es un 400. */
    @Test
    void compararConUnSteamidMalOConsigoMismoDaUn400() throws Exception {
        mvc.perform(get("/api/recommendations/compare").param("steamid", "abc").with(authentication(as(MEOW))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(STEAMID_MAL));
        mvc.perform(get("/api/recommendations/compare").param("steamid", MEOW).with(authentication(as(MEOW))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Elige otro perfil: ese eres tú."));
    }

    /** «Parecidos a este» solo con juegos de tu biblioteca: uno que no es tuyo, 404; un appid que no es un número, 400. */
    @Test
    void parecidosAUnJuegoQueNoEsTuyoDaUn404() throws Exception {
        mvc.perform(get("/api/games").param("steamid", NUEVO)).andExpect(status().isOk()); // tiene 620 y 413150
        mvc.perform(get("/api/recommendations/like").param("appid", "646570").with(authentication(as(NUEVO))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value(NO_ES_TUYO));
        mvc.perform(get("/api/recommendations/like").param("appid", "abc").with(authentication(as(NUEVO))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(APPID_MAL));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-3", "1001"})
    void horasFueraDeRangoDaUn400(String hours) throws Exception {
        mvc.perform(get("/api/recommendations/backlog").param("hours", hours).with(authentication(as(MEOW))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("hours debe estar entre 0,5 y 1000."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.1", "1.5", "NaN"})
    void exploreFueraDeRangoDaUn400(String explore) throws Exception {
        mvc.perform(get("/api/recommendations/backlog").param("explore", explore).with(authentication(as(MEOW))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("explore debe estar entre 0 y 1."));
    }

    @Test
    void unDueloConAppidsNegativosDaUn400() throws Exception {
        mvc.perform(post("/api/duels").with(authentication(as(MEOW))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"a\":-1,\"b\":620,\"winner\":620}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Los appid del duelo tienen que ser positivos."));
    }

    /** Un navegador no tiene por qué subir 20 001 estados: se corta antes de tocar la base de datos. */
    @Test
    void unEstadoDemasiadoGrandeDaUn400() throws Exception {
        String status = IntStream.rangeClosed(1, 20_001).mapToObj(i -> "\"" + i + "\":\"pasado\"")
                .collect(Collectors.joining(",", "{", "}"));
        mvc.perform(post("/api/state").with(authentication(as(MEOW))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":" + status + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Demasiados estados: como mucho 20000."));
    }

    /**
     * Sin la biblioteca guardada no se puede saber qué juegos son tuyos. Mejor un 409 que tirar lo del navegador: el
     * frontend lo conserva y vuelve a sincronizar al descargar la biblioteca.
     */
    @Test
    void sinBibliotecaGuardadaNoSeMezcla() throws Exception {
        String sinBiblioteca = "76561198000000092";
        mvc.perform(post("/api/state").with(authentication(as(sinBiblioteca))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":{\"620\":\"pasado\"}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(SIN_BIBLIOTECA));
    }

    /** Solo se guardan los juegos de tu biblioteca: el resto se ignora, como los estados que no existen. */
    @Test
    void losAppidQueNoSonTuyosSeIgnoran() throws Exception {
        jdbc.update("delete from game_status where steamid = ?", NUEVO);
        jdbc.update("delete from duel where steamid = ?", NUEVO);
        jdbc.update("delete from endless_dismissed where steamid = ?", NUEVO);
        mvc.perform(get("/api/games").param("steamid", NUEVO)).andExpect(status().isOk()); // tiene 620 y 413150

        mvc.perform(post("/api/state").with(authentication(as(NUEVO))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"status": {"620": "pasado", "730": "jugando"},
                                 "duels": {"620|413150": 620, "620|730": 730},
                                 "dismissed": [413150, 730]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status.620").value("pasado"))
                .andExpect(jsonPath("$.status.730").doesNotExist())
                .andExpect(jsonPath("$.duels['620|413150']").value(620))
                .andExpect(jsonPath("$.duels['620|730']").doesNotExist())
                .andExpect(jsonPath("$.dismissed").value(org.hamcrest.Matchers.contains(413150)));
    }

    /**
     * Cambiar un estado, responder un duelo o descartar la sugerencia de juego sin final: solo con juegos de tu
     * biblioteca guardada, la misma regla que al mezclar. Quitar un estado sí se puede siempre (es volver al deducido).
     */
    @Test
    void conUnJuegoQueNoEsTuyoDaUn404() throws Exception {
        mvc.perform(get("/api/games").param("steamid", NUEVO)).andExpect(status().isOk()); // tiene 620 y 413150, no 730

        mvc.perform(put("/api/status").param("appid", "730").with(authentication(as(NUEVO))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"pasado\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value(NO_ES_TUYO));
        mvc.perform(post("/api/duels").with(authentication(as(NUEVO))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"a\":620,\"b\":730,\"winner\":730}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value(NO_ES_TUYO));
        mvc.perform(put("/api/dismissed").param("appid", "730").with(authentication(as(NUEVO))).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value(NO_ES_TUYO));

        mvc.perform(put("/api/status").param("appid", "730").with(authentication(as(NUEVO))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"\"}"))
                .andExpect(status().isOk());
        mvc.perform(put("/api/status").param("appid", "620").with(authentication(as(NUEVO))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"pasado\"}"))
                .andExpect(status().isOk());
    }

    /** Responder un duelo nuevo lo crea (201); volver a responderlo lo actualiza (200) y sigue habiendo una fila. */
    @Test
    void unDueloNuevoDa201YRepetirloDa200() throws Exception {
        jdbc.update("delete from duel where steamid = ?", NUEVO);
        mvc.perform(get("/api/games").param("steamid", NUEVO)).andExpect(status().isOk()); // tiene 620 y 413150

        mvc.perform(post("/api/duels").with(authentication(as(NUEVO))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"a\":620,\"b\":413150,\"winner\":620}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/duels").with(authentication(as(NUEVO))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"a\":413150,\"b\":620,\"winner\":413150}"))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select winner from duel where steamid = ?", Long.class, NUEVO))
                .isEqualTo(413150L);
    }

    /**
     * «No me interesa» quita el juego del backlog recomendado; quitar la opinión lo devuelve. Se guarda también de
     * juegos que no tienes, y una opinión inventada es un 400.
     */
    @Test
    void lasOpinionesSeGuardanYQuitanLoQueNoTeInteresa() throws Exception {
        mvc.perform(get("/api/games").param("steamid", MEOW)).andExpect(status().isOk());
        String hades2 = "1145350";
        java.util.function.Supplier<String> backlog = () -> {
            try {
                return mvc.perform(get("/api/recommendations/backlog").with(authentication(as(MEOW))))
                        .andReturn().getResponse().getContentAsString();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        assertThat(backlog.get()).contains("\"appid\":" + hades2);

        try {
            mvc.perform(put("/api/feedback").param("appid", hades2).with(authentication(as(MEOW))).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"opinion\":\"dislike\"}"))
                    .andExpect(status().isNoContent());
            mvc.perform(put("/api/feedback").param("appid", "999999").with(authentication(as(MEOW))).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"opinion\":\"like\"}"))
                    .andExpect(status().isNoContent()); // un juego que no tiene
            mvc.perform(get("/api/feedback").with(authentication(as(MEOW))))
                    .andExpect(jsonPath("$['1145350']").value("dislike"))
                    .andExpect(jsonPath("$['999999']").value("like"));
            assertThat(backlog.get()).doesNotContain("\"appid\":" + hades2);

            mvc.perform(put("/api/feedback").param("appid", hades2).with(authentication(as(MEOW))).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"opinion\":\"meh\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("opinion tiene que ser like, dislike o vacía."));
        } finally {
            for (String appid : List.of(hades2, "999999")) {
                mvc.perform(put("/api/feedback").param("appid", appid).with(authentication(as(MEOW))).with(csrf())
                                .contentType(MediaType.APPLICATION_JSON).content("{\"opinion\":\"\"}"))
                        .andExpect(status().isNoContent());
            }
        }
        assertThat(backlog.get()).contains("\"appid\":" + hades2);
        mvc.perform(get("/api/feedback").with(authentication(as(MEOW)))).andExpect(jsonPath("$").isEmpty());
    }

    /** Reiniciar los duelos borra solo los tuyos: los de otro perfil siguen ahí. Sin sesión, 401. */
    @Test
    void reiniciarLosDuelosBorraSoloLosTuyos() throws Exception {
        jdbc.update("delete from duel where steamid in (?, ?)", NUEVO, MEOW);
        mvc.perform(get("/api/games").param("steamid", NUEVO)).andExpect(status().isOk()); // tiene 620 y 413150
        mvc.perform(get("/api/games").param("steamid", MEOW)).andExpect(status().isOk());
        jdbc.update("insert into duel (steamid, appa, appb, winner) values (?, 620, 413150, 620)", NUEVO);
        jdbc.update("insert into duel (steamid, appa, appb, winner) values (?, 620, 413150, 620)", MEOW);

        mvc.perform(delete("/api/duels").with(authentication(as(NUEVO))).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from duel where steamid = ?", Integer.class, NUEVO)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from duel where steamid = ?", Integer.class, MEOW)).isEqualTo(1);
        mvc.perform(get("/api/state").with(authentication(as(NUEVO))))
                .andExpect(jsonPath("$.duels").isEmpty());

        mvc.perform(delete("/api/duels").with(csrf())).andExpect(status().isUnauthorized());
    }

    @Test
    void sinBibliotecaGuardadaNoSeGuardaNada() throws Exception {
        String sinBiblioteca = "76561198000000093";
        mvc.perform(put("/api/status").param("appid", "620").with(authentication(as(sinBiblioteca))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"pasado\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(SIN_BIBLIOTECA));
        mvc.perform(post("/api/duels").with(authentication(as(sinBiblioteca))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"a\":620,\"b\":413150,\"winner\":620}"))
                .andExpect(status().isConflict());
        mvc.perform(put("/api/dismissed").param("appid", "620").with(authentication(as(sinBiblioteca))).with(csrf()))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select count(*) from profile where steamid = ?", Integer.class, sinBiblioteca))
                .isZero();
    }

    /** El estado se comprueba con la anotación del cuerpo, antes de llegar al servicio. */
    @Test
    void unEstadoInventadoDaUn400() throws Exception {
        mvc.perform(put("/api/status").param("appid", "620").with(authentication(as(MEOW))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"regular\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(
                        "Estado no válido: tiene que ser sin_tocar, pendiente, jugando, pasado, abandonado o sin_final."));
    }

    /** La lista del mensaje sale del enum: si se añade un estado, el mensaje lo nombra sin tocar nada más. */
    @Test
    void elMensajeNombraTodosLosEstados() throws Exception {
        String error = mvc.perform(put("/api/status").param("appid", "620").with(authentication(as(MEOW))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"regular\"}"))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        for (Status s : Status.values()) assertThat(error).contains(s.value());
    }

    @Test
    void unRetoSeCreaSeCambiaYSeQuita() throws Exception {
        String yo = "76561198000000094"; // sin biblioteca: los retos no la necesitan
        mvc.perform(get("/api/challenges").with(authentication(as(yo))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(put("/api/challenges").with(authentication(as(yo))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"pasar\",\"target\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].label").value("Pasar 3 juegos"))
                .andExpect(jsonPath("$[0].progress").value(0))
                .andExpect(jsonPath("$[0].done").value(false));
        mvc.perform(put("/api/challenges").with(authentication(as(yo))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"pasar\",\"target\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].target").value(5));
        mvc.perform(delete("/api/challenges").param("kind", "pasar").with(authentication(as(yo))).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from challenge where steamid = ?", Integer.class, yo)).isZero();
    }

    @Test
    void unRetoMalFormadoDaUn400() throws Exception {
        mvc.perform(put("/api/challenges").with(authentication(as(MEOW))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"ganar\",\"target\":3}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("kind tiene que ser pasar, horas o reducir."));
        mvc.perform(put("/api/challenges").with(authentication(as(MEOW))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"horas\",\"target\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("target tiene que estar entre 1 y 1000."));
        mvc.perform(delete("/api/challenges").param("kind", "ganar").with(authentication(as(MEOW))).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("kind tiene que ser pasar, horas o reducir."));
    }
}

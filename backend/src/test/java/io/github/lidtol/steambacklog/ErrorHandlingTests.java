package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.lidtol.steambacklog.exception.SteamRateLimitedException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Todos los errores salen con el mismo envoltorio { "error": "..." } y en español, también los que Spring lanza
 * antes de llegar a los controladores (parámetros mal formados, JSON inválido) y los inesperados.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
@AutoConfigureMockMvc
@Import(ErrorHandlingTests.ThrowingController.class)
class ErrorHandlingTests {

    private static final String COOP = "76561198000000003";
    private static final String NUEVO = "76561198000000005";

    @Autowired
    MockMvc mvc;

    private static UsernamePasswordAuthenticationToken as(String steamid) {
        return UsernamePasswordAuthenticationToken.authenticated(steamid, null, List.of());
    }

    /**
     * Ninguna ruta real tiene parámetros obligatorios ni deja provocar a propósito un choque en la base de datos o
     * un fallo inesperado, así que este controlador los lanza. Al estar anidado en un test, el escaneo de
     * componentes lo ignora: solo existe en este contexto gracias al @Import.
     */
    @RestController
    static class ThrowingController {

        @GetMapping("/api/test-errors/required")
        String required(@RequestParam String name) {
            return name;
        }

        @GetMapping("/api/test-errors/integrity")
        String integrity() {
            throw new DataIntegrityViolationException("Duplicate entry '1-620' for key 'uk_game_status'");
        }

        /** Como cuando la tienda de Steam responde 429 (StoreClient). */
        @GetMapping("/api/test-errors/limited")
        String limited() {
            throw new SteamRateLimitedException("Steam está limitando las peticiones.", 120);
        }

        @GetMapping("/api/test-errors/boom")
        String boom() {
            throw new IllegalStateException("detalle interno: contraseña=1234");
        }
    }

    /** El frontend manda explore como número: con texto, 400 con el mensaje en español, no el JSON de Spring. */
    @Test
    void unParametroDelTipoEquivocadoDaUn400ConMensaje() throws Exception {
        mvc.perform(get("/api/recommendations/backlog").param("explore", "abc").with(authentication(as(COOP))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("El parámetro «explore» tiene que ser un número."));
    }

    @Test
    void unBooleanoInvalidoTambienSeExplica() throws Exception {
        mvc.perform(get("/api/recommendations/backlog").param("short", "quizas").with(authentication(as(COOP))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("verdadero o falso")));
    }

    @Test
    void unParametroObligatorioQueFaltaDaUn400() throws Exception {
        mvc.perform(get("/api/test-errors/required").with(authentication(as(COOP))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Falta el parámetro «name»."));
    }

    /** Un JSON mal formado al cambiar el estado de un juego: 400 con nuestro mensaje, no el de Jackson. */
    @Test
    void unJsonMalFormadoDaUn400() throws Exception {
        mvc.perform(put("/api/status").param("appid", "620").with(authentication(as(COOP))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Los datos enviados no son un JSON válido: revisa comas, comillas y llaves."));
    }

    /**
     * Una clave mal escrita no puede borrar nada. Jackson ignora «estado» porque no la conoce, así que status llega a
     * null: antes eso contaba como vacío, se borraba el estado elegido y la respuesta era 200.
     */
    @Test
    void unaClaveMalEscritaNoBorraElEstado() throws Exception {
        mvc.perform(get("/api/games").param("steamid", NUEVO)).andExpect(status().isOk()); // tiene 620 y 413150
        mvc.perform(put("/api/status").param("appid", "620").with(authentication(as(NUEVO))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"pasado\"}"))
                .andExpect(status().isOk());
        mvc.perform(put("/api/status").param("appid", "620").with(authentication(as(NUEVO))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"estado\": \"jugando\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("Falta el campo «status»")));
        mvc.perform(get("/api/state").with(authentication(as(NUEVO))))
                .andExpect(jsonPath("$.status['620']").value("pasado"));
        // vacío sí borra: es la forma explícita de volver al estado deducido
        mvc.perform(put("/api/status").param("appid", "620").with(authentication(as(NUEVO))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/state").with(authentication(as(NUEVO))))
                .andExpect(jsonPath("$.status['620']").doesNotExist());
    }

    /** Un JSON bien escrito al que le falta un campo dice cuál falta, no que el JSON no es válido. */
    @Test
    void unCampoQueFaltaSeNombra() throws Exception {
        mvc.perform(post("/api/duels").with(authentication(as(COOP))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"a\": 620, \"b\": 413150}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Falta el campo «winner»."));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"a\": \"quizas\", \"b\": 413150, \"winner\": 620} | El campo «a» tiene que ser un número entero.",
            "{\"a\": 620.7, \"b\": 413150, \"winner\": 620}    | El campo «a» tiene que ser un número entero.",
    })
    void unCampoDelTipoEquivocadoSeNombra(String body, String error) throws Exception {
        mvc.perform(post("/api/duels").with(authentication(as(COOP))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(error));
    }

    @Test
    void sinCuerpoSeDiceQueFalta() throws Exception {
        mvc.perform(post("/api/duels").with(authentication(as(COOP))).with(csrf()).contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Falta el cuerpo de la petición (un JSON)."));
    }

    /** 405 con la cabecera Allow, que la RFC 9110 exige: dice qué métodos sí acepta la ruta. */
    @Test
    void unMetodoNoPermitidoDaUn405ConAllow() throws Exception {
        mvc.perform(patch("/api/duels").with(authentication(as(COOP))).with(csrf()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", containsString("POST")))
                .andExpect(header().string("Allow", containsString("DELETE")))
                .andExpect(jsonPath("$.error").value("Petición no válida (código 405)."));
    }

    /** Texto donde va JSON: 415, y Accept dice qué tipos sabe leer. */
    @Test
    void unCuerpoQueNoEsJsonDaUn415() throws Exception {
        mvc.perform(post("/api/duels").with(authentication(as(COOP))).with(csrf())
                        .contentType(MediaType.TEXT_PLAIN).content("620 contra 413150"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string("Accept", containsString("application/json")));
    }

    /** Pedir la respuesta en un formato que la API no sabe dar: 406. */
    @Test
    void pedirXmlDaUn406() throws Exception {
        mvc.perform(get("/api/state").with(authentication(as(COOP))).accept(MediaType.APPLICATION_XML))
                .andExpect(status().isNotAcceptable());
    }

    /** Un choque con una restricción única es un conflicto (409), y el SQL no sale de la aplicación. */
    @Test
    void unaViolacionDeIntegridadDaUn409SinDetallesDeLaBase() throws Exception {
        mvc.perform(get("/api/test-errors/integrity").with(authentication(as(COOP))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(containsString("Recarga la página")))
                .andExpect(content().string(not(containsString("uk_game_status"))));
    }

    /** Un 429 de Steam lleva la espera en el JSON y en la cabecera, igual que el del límite por IP. */
    @Test
    void unLimiteDeSteamMandaRetryAfter() throws Exception {
        mvc.perform(get("/api/test-errors/limited").with(authentication(as(COOP))))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"))
                .andExpect(jsonPath("$.retryAfter").value(120));
    }

    /** Lo inesperado da un 500 genérico: ni el mensaje de la excepción ni la traza llegan al cliente. */
    @Test
    void unErrorInesperadoDaUn500SinDetallesInternos() throws Exception {
        String body = mvc.perform(get("/api/test-errors/boom").with(authentication(as(COOP))))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Algo ha fallado en el servidor. Inténtalo de nuevo en un rato."))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("contraseña", "IllegalStateException", "at io.github");
    }

    /** El manejador genérico no convierte en 500 los errores normales de Spring: una ruta que no existe sigue siendo 404. */
    @Test
    void unaRutaQueNoExisteSigueSiendoUn404() throws Exception {
        mvc.perform(get("/api/no-existe").with(authentication(as(COOP))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("No existe esa dirección."));
    }
}

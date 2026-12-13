package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.lidtol.steambacklog.exception.SteamRateLimitedException;
import io.github.lidtol.steambacklog.exception.SteamUnavailableException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
@ExtendWith(OutputCaptureExtension.class)
@Import(ErrorHandlingTests.ThrowingController.class)
class ErrorHandlingTests {

    private static final String COOP = "76561198000000003";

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

        /** Como cuando la Web API de Steam no responde (RealSteamSource). */
        @GetMapping("/api/test-errors/unavailable")
        String unavailable() {
            throw new SteamUnavailableException("Read timed out");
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
        mvc.perform(get("/api/test-errors/required"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Falta el parámetro «name»."));
    }

    /** Un JSON mal formado al cambiar el estado de un juego: 400 con nuestro mensaje, no el de Jackson. */
    @Test
    void unJsonMalFormadoDaUn400() throws Exception {
        mvc.perform(put("/api/status").param("appid", "620").with(authentication(as(COOP))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Los datos enviados no son un JSON válido."));
    }

    /** Un choque con una restricción única es un conflicto (409), y el SQL no sale de la aplicación. */
    @Test
    void unaViolacionDeIntegridadDaUn409SinDetallesDeLaBase() throws Exception {
        mvc.perform(get("/api/test-errors/integrity"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(containsString("Recarga la página")))
                .andExpect(content().string(not(containsString("uk_game_status"))));
    }

    /** Un 429 de Steam lleva la espera en el JSON y en la cabecera, igual que el del límite por IP. */
    @Test
    void unLimiteDeSteamMandaRetryAfter() throws Exception {
        mvc.perform(get("/api/test-errors/limited"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "120"))
                .andExpect(jsonPath("$.retryAfter").value(120));
    }

    /**
     * Un fallo de Steam deja una línea WARN con el motivo y el X-Correlation-ID de la respuesta: con ese id, que el
     * usuario ve en el JSON, se encuentra en el log qué pasó.
     */
    @Test
    void unFalloDeSteamQuedaEnElLogConSuCorrelationId(CapturedOutput log) throws Exception {
        String id = mvc.perform(get("/api/test-errors/unavailable"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getHeader("X-Correlation-ID");
        mvc.perform(get("/api/test-errors/limited")).andExpect(status().isTooManyRequests());

        assertThat(log.getOut()).containsPattern("WARN \\[" + id + "\\].*Steam no responde \\(502\\): Read timed out")
                .contains("Steam limita las peticiones (429): reintentar en 120 s");
    }

    /** Lo inesperado da un 500 genérico: ni el mensaje de la excepción ni la traza llegan al cliente. */
    @Test
    void unErrorInesperadoDaUn500SinDetallesInternos() throws Exception {
        String body = mvc.perform(get("/api/test-errors/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Algo ha fallado en el servidor. Inténtalo de nuevo en un rato."))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("contraseña", "IllegalStateException", "at io.github");
    }

    /** El manejador genérico no convierte en 500 los errores normales de Spring: una ruta que no existe sigue siendo 404. */
    @Test
    void unaRutaQueNoExisteSigueSiendoUn404() throws Exception {
        mvc.perform(get("/api/no-existe"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("No existe esa dirección."));
    }
}

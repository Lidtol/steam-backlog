package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.lidtol.steambacklog.exception.SteamRateLimitedException;
import io.github.lidtol.steambacklog.exception.SteamUnavailableException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Un fallo de Steam (502 o 429) deja una línea WARN con el motivo y el X-Correlation-ID de la respuesta: con ese id,
 * que el usuario ve en el JSON de error, se encuentra en el log qué pasó.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Import(SteamErrorLogTests.FailingSteamController.class)
class SteamErrorLogTests {

    @Autowired
    MockMvc mvc;

    /** Lanza lo mismo que RealSteamSource y StoreClient cuando Steam falla. Solo existe en este contexto (@Import). */
    @RestController
    static class FailingSteamController {

        @GetMapping("/api/test-steam/unavailable")
        String unavailable() {
            throw new SteamUnavailableException("Read timed out");
        }

        @GetMapping("/api/test-steam/limited")
        String limited() {
            throw new SteamRateLimitedException("Steam está limitando las peticiones.", 120);
        }
    }

    @Test
    void unFalloDeSteamQuedaEnElLogConSuCorrelationId(CapturedOutput log) throws Exception {
        String id = mvc.perform(get("/api/test-steam/unavailable").with(user("76561198000000003")))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getHeader("X-Correlation-ID");
        mvc.perform(get("/api/test-steam/limited").with(user("76561198000000003")))
                .andExpect(status().isTooManyRequests());

        assertThat(log.getOut()).containsPattern("WARN \\[" + id + "\\].*Steam no responde \\(502\\): Read timed out")
                .contains("Steam limita las peticiones (429): reintentar en 120 s");
    }
}

package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.lidtol.steambacklog.config.CorrelationIdFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Cada respuesta lleva X-Correlation-ID, el mismo que va en el JSON de error y en las líneas del log de esa petición:
 * con él se encuentra en el log qué le pasó a una petición concreta.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
@AutoConfigureMockMvc
@Import(ErrorHandlingTests.ThrowingController.class)
@ExtendWith(OutputCaptureExtension.class)
class CorrelationIdTests {

    private static final String UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @Autowired
    MockMvc mvc;

    @Test
    void sinCabeceraSeGeneraUnoNuevo() throws Exception {
        String id = mvc.perform(get("/api/durations").param("steamid", "76561198000000001"))
                .andReturn().getResponse().getHeader(CorrelationIdFilter.HEADER);
        assertThat(id).matches(UUID);
    }

    @Test
    void elDelClienteSeRespetaYVaEnElError() throws Exception {
        mvc.perform(get("/api/recommendations/backlog").header(CorrelationIdFilter.HEADER, "demo-defensa-1"))
                .andExpect(status().isUnauthorized()) // lo responde Spring Security, antes de los controladores
                .andExpect(header().string(CorrelationIdFilter.HEADER, "demo-defensa-1"))
                .andExpect(jsonPath("$.correlationId").value("demo-defensa-1"));
    }

    /** Lo que manda el cliente acaba en el log: con saltos de línea o caracteres raros se cambia por uno nuevo. */
    @Test
    void unoNoValidoSeCambia() throws Exception {
        String id = mvc.perform(get("/api/durations").param("steamid", "76561198000000001")
                        .header(CorrelationIdFilter.HEADER, "x\nERROR línea falsa"))
                .andReturn().getResponse().getHeader(CorrelationIdFilter.HEADER);
        assertThat(id).matches(UUID);
    }

    /** El caso de la defensa: un 500 en el que el cliente solo ve el id, y con él se encuentra la traza en el log. */
    @Test
    void conElIdDeUn500SeEncuentraLaTrazaEnElLog(CapturedOutput log) throws Exception {
        String id = mvc.perform(get("/api/test-errors/boom").with(user("76561198000000003")))
                .andExpect(status().isInternalServerError())
                .andReturn().getResponse().getHeader(CorrelationIdFilter.HEADER);
        mvc.perform(get("/api/test-errors/boom").with(user("76561198000000003")))
                .andExpect(jsonPath("$.correlationId").exists());

        assertThat(log.getOut()).containsPattern("ERROR \\[" + id + "\\] .*Error inesperado");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull(); // el hilo queda limpio para la siguiente
    }
}

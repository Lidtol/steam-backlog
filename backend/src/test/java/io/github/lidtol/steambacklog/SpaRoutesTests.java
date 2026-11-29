package io.github.lidtol.steambacklog;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Las pantallas del front tienen su propia URL, pero solo existen en Angular: al recargar en una de ellas, el
 * servidor tiene que devolver index.html para que Angular arranque y pinte la pantalla, sin tapar la API.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
@AutoConfigureMockMvc
class SpaRoutesTests {

    @Autowired
    MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"/biblioteca", "/que-jugar", "/descubrir", "/estadisticas"})
    void recargarEnUnaRutaDelFrontDevuelveLaApp(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/no-existe", "/api/estadisticas"})
    void unaRutaDeLaApiQueNoExisteSigueSiendoUn404EnJson(String path) throws Exception {
        mvc.perform(get(path))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("No existe esa dirección."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/no-existe", "/estadisticas/2026"})
    void loQueNoEsUnaPantallaDelFrontTampocoDevuelveLaApp(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isNotFound());
    }
}

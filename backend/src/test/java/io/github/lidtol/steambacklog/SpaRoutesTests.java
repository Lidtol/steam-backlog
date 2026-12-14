package io.github.lidtol.steambacklog;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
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
    @ValueSource(strings = {"/biblioteca", "/que-jugar", "/descubrir", "/comparar", "/estadisticas"})
    void recargarEnUnaRutaDelFrontDevuelveLaApp(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/no-existe", "/api/estadisticas"})
    void unaRutaDeLaApiQueNoExisteSigueSiendoUn404EnJson(String path) throws Exception {
        // con sesión: sin ella es un 401, porque lo que no se nombra como público en /api exige sesión (SecurityTests)
        mvc.perform(get(path).with(authentication(UsernamePasswordAuthenticationToken.authenticated(
                        "76561198000000001", null, List.of()))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("No existe esa dirección."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/no-existe", "/estadisticas/2026"})
    void loQueNoEsUnaPantallaDelFrontTampocoDevuelveLaApp(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isNotFound());
    }
}

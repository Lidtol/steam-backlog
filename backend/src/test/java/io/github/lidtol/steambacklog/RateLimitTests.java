package io.github.lidtol.steambacklog;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * El límite de peticiones por IP. Este contexto baja el cupo de lo que llama a Steam a 2 para no tener que lanzar
 * decenas de peticiones; el resto de tests usa los límites normales de application.properties.
 */
@SpringBootTest(properties = {"steam.api-key=", "app.rate-limit.steam.capacity=2"})
@ActiveProfiles("offline")
@AutoConfigureMockMvc
class RateLimitTests {

    private static final String MEOW = "76561198000000001";

    @Autowired
    MockMvc mvc;

    /** MockMvc manda todo desde 127.0.0.1: así cada test usa su propia IP y no gasta el cupo de los demás. */
    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    @Test
    void pasadoElCupoDaUn429ConRetryAfterYOtraIpSigueFuncionando() throws Exception {
        String ip = "203.0.113.10";
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/resolve").param("q", MEOW).with(from(ip))).andExpect(status().isOk());
        }

        mvc.perform(get("/api/resolve").param("q", MEOW).with(from(ip)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error", containsString("espera")))
                .andExpect(jsonPath("$.retryAfter").isNumber());

        mvc.perform(get("/api/resolve").param("q", MEOW).with(from("203.0.113.20"))).andExpect(status().isOk());
    }

    /** Lo que no llama a Steam tiene su propio cupo, más amplio: agotar el de Steam no lo bloquea. */
    @Test
    void agotarElCupoDeSteamNoBloqueaElResto() throws Exception {
        String ip = "203.0.113.30";
        for (int i = 0; i < 3; i++) mvc.perform(get("/api/resolve").param("q", MEOW).with(from(ip)));

        mvc.perform(get("/api/games/status").param("steamid", MEOW).with(from(ip))).andExpect(status().isOk());
    }
}

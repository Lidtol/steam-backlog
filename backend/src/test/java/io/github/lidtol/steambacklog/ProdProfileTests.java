package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.lidtol.steambacklog.config.PublicUrlCheck;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * El perfil prod (el del Dockerfile). Se carga junto con offline para no necesitar MySQL ni Steam: offline va
 * después y solo cambia la base de datos y el Steam falso; lo demás sale de application-prod.properties.
 */
@SpringBootTest(properties = {"steam.api-key=", "PUBLIC_URL=http://localhost:3000"})
@ActiveProfiles({"prod", "offline"})
@AutoConfigureMockMvc
class ProdProfileTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    Environment env;

    @Test
    void swaggerNoSePublica() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
        mvc.perform(get("/swagger-ui.html")).andExpect(status().isNotFound());
    }

    @Test
    void laCookieDeSesionEsSecureYDuraMenos() {
        assertThat(env.getProperty("server.servlet.session.cookie.secure")).isEqualTo("true");
        assertThat(env.getProperty("server.servlet.session.timeout")).isEqualTo("7d");
        assertThat(env.getProperty("server.forward-headers-strategy")).isEqualTo("framework");
        assertThat(env.getProperty("server.address")).isEqualTo("0.0.0.0");
    }

    @Test
    void sinPublicUrlNoArranca() {
        assertThatThrownBy(() -> new PublicUrlCheck(""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PUBLIC_URL");
        assertThatThrownBy(() -> new PublicUrlCheck("http://backlog.example.com"))
                .hasMessageContaining("https://");
        assertThatThrownBy(() -> new PublicUrlCheck("backlog.example.com"))
                .hasMessageContaining("https://");
    }

    @Test
    void valenHttpsYLocalhostParaProbarEnCasa() {
        new PublicUrlCheck("https://algo.trycloudflare.com");
        new PublicUrlCheck("http://localhost:3000");
        new PublicUrlCheck("http://127.0.0.1:3000/");
    }
}

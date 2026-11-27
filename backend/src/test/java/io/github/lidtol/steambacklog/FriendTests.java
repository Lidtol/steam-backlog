package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tus amigos de Steam con sus bibliotecas, con el Steam falso del perfil offline. Con su propio cupo de peticiones:
 * /api/friends y /api/games cuentan como llamadas a Steam, y con el cupo normal (compartido por las clases de test
 * que usan el mismo contexto) SecurityTests se quedaba sin él y recibía 429.
 */
@SpringBootTest(properties = {"steam.api-key=", "app.rate-limit.steam.capacity=100"})
@ActiveProfiles("offline")
@AutoConfigureMockMvc
class FriendTests {

    private static final String MEOW = "76561198000000001";
    private static final String PRIVADO = "76561198000000004";
    private static final String NUEVO = "76561198000000005";

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    private static UsernamePasswordAuthenticationToken as(String steamid) {
        return UsernamePasswordAuthenticationToken.authenticated(steamid, null, List.of());
    }

    /** Como en la app: al entrar se descarga tu biblioteca y después se abre la lista de amigos. */
    private List<Map<String, Object>> friendsOf(String steamid) throws Exception {
        mvc.perform(get("/api/games").param("steamid", steamid));
        String body = mvc.perform(get("/api/friends").with(authentication(as(steamid))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readValue(body, new TypeReference<>() {});
    }

    @Test
    void salenTusAmigosConSusJuegosOrdenadosPorLosQueTeneisEnComun() throws Exception {
        List<Map<String, Object>> friends = friendsOf(MEOW);

        assertThat(friends).extracting(f -> f.get("steamid")).containsExactlyInAnyOrder(
                "76561198000000002", "76561198000000003", PRIVADO, "76561198000000006", "76561198000000007",
                "76561198000000008");
        // el nombre público de players.json, no el personalizado
        assertThat(friends).anySatisfy(f -> assertThat(f.get("name")).isEqualTo("SoulsEnjoyer"));
        // los que tienen biblioteca pública traen juegos y, con meowtester, alguno en común
        assertThat(friends).filteredOn(f -> !PRIVADO.equals(f.get("steamid")))
                .allSatisfy(f -> assertThat(((Number) f.get("games")).intValue()).isPositive())
                .anySatisfy(f -> assertThat(((Number) f.get("common")).intValue()).isPositive());
        assertThat(friends).extracting(f -> ((Number) f.get("common")).longValue())
                .isSortedAccordingTo(Comparator.reverseOrder());
    }

    @Test
    void unAmigoConLaBibliotecaPrivadaSaleSinJuegos() throws Exception {
        assertThat(friendsOf(MEOW)).filteredOn(f -> PRIVADO.equals(f.get("steamid")))
                .singleElement()
                .satisfies(f -> {
                    assertThat(f.get("name")).isEqualTo("PerfilPrivado");
                    assertThat(((Number) f.get("games")).intValue()).isZero();
                    assertThat(((Number) f.get("common")).intValue()).isZero();
                });
    }

    @Test
    void sinAmigosLaListaEstaVacia() throws Exception {
        assertThat(friendsOf(NUEVO)).isEmpty();
    }

    @Test
    void hayQueIniciarSesion() throws Exception {
        mvc.perform(get("/api/friends"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", containsString("Inicia sesión")));
    }
}

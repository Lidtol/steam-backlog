package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * El contrato de la API son los DTOs de dto/, no los records de los algoritmos ni de los clientes de Steam: así se
 * puede cambiar un algoritmo sin romper el frontend. Swagger lo deja ver, porque lista los esquemas que devuelve.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
@AutoConfigureMockMvc
class OpenApiTests {

    @Autowired
    MockMvc mvc;

    @Test
    void swaggerMuestraLosDtosYNingunTipoInterno() throws Exception {
        String json = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode schemas = JsonMapper.builder().build().readTree(json).path("components").path("schemas");
        List<String> names = new ArrayList<>();
        schemas.propertyNames().forEach(names::add);

        assertThat(names).contains("GameDto", "AchievementsDto", "StoreInfoDto", "CatalogEntryDto",
                "BacklogGameDto", "SimilarDto", "SuggestionDto");
        // los records de recommend/ y steam/ que antes salían tal cual
        assertThat(names).doesNotContain("Scored", "Result", "Suggestion", "Game", "Achievements", "StoreInfo", "Known");
    }

    /** Los códigos de error de cada operación salen en Swagger, con el JSON de error (ApiError) como cuerpo. */
    @Test
    void swaggerDocumentaLosErroresDeCadaOperacion() throws Exception {
        String json = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode paths = JsonMapper.builder().build().readTree(json).path("paths");
        JsonNode status = paths.path("/api/status").path("put").path("responses");
        JsonNode duels = paths.path("/api/duels").path("post").path("responses");

        List<String> codes = new ArrayList<>();
        status.propertyNames().forEach(codes::add);
        assertThat(codes).contains("200", "400", "401", "403", "404", "409");
        assertThat(status.path("404").path("content").path("*/*").path("schema").path("$ref").asString())
                .endsWith("/ApiError");
        assertThat(duels.has("201")).isTrue();
        assertThat(duels.has("200")).isTrue();
    }
}

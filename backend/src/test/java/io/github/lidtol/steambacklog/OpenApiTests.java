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
}

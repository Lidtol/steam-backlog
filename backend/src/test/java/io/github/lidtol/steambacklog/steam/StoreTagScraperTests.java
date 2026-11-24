package io.github.lidtol.steambacklog.steam;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lectura de las etiquetas de la página de un juego, con páginas guardadas en src/test/resources/fixtures. Si Steam
 * cambia la página, se guarda una nueva aquí y se ajusta {@link StoreTagScraper} hasta que pasen.
 */
class StoreTagScraperTests {

    private final JsonMapper json = JsonMapper.builder().build();

    private static String page(String name) throws IOException {
        try (InputStream in = new ClassPathResource("fixtures/" + name).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void leeLaListaCompletaEnOrdenYSeQuedaConLasDiezPrimeras() throws IOException {
        assertThat(StoreTagScraper.tags(page("tienda-pagina-juego.html"), json))
                .hasSize(StoreTagScraper.MAX_TAGS)
                .startsWith("Action Roguelike", "Action", "Roguelike")
                .endsWith("Singleplayer")
                .doesNotContain("Dungeon Crawler");
    }

    @Test
    void sinLaListaEnJsonUsaLosEnlacesVisibles() throws IOException {
        assertThat(StoreTagScraper.tags(page("tienda-solo-enlaces.html"), json))
                .containsExactly("Precision Platformer", "Great Soundtrack", "Pixel Graphics", "Rock & Roll");
    }

    @Test
    void unaPaginaSinEtiquetasDaUnaListaVacia() {
        assertThat(StoreTagScraper.tags("<html><body>Este juego no está disponible en tu región.</body></html>", json))
                .isEmpty();
    }
}

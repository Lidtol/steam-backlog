package io.github.lidtol.steambacklog.steam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.lidtol.steambacklog.repository.AppName;
import io.github.lidtol.steambacklog.steam.SteamSource.Reviews;
import io.github.lidtol.steambacklog.steam.SteamSource.StoreInfo;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * El catálogo de V6 (game, tag, game_tag), que sustituye a cache.json. La versión real de Steam se prueba con una
 * tienda de mentira que cuenta las peticiones: si una instancia nueva (como tras reiniciar el backend) no necesita
 * pedir nada, es que los datos estaban en la base de datos y no en memoria. Cada test usa sus propios appid
 * porque la base H2 se comparte entre tests.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
class CatalogTests {

    private static final String TAGS_PAGE = """
            <script>InitAppTagModal( APPID, [{"tagid":1,"name":"Roguelike"},{"tagid":2,"name":"Cozy"},\
            {"tagid":3,"name":"Pixel Graphics"}], [], "x" );</script>
            """;

    @Autowired
    GameCatalog catalog;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcTemplate jdbc;

    /**
     * Tienda falsa: responde según el principio de la ruta (appdetails, app, appreviews) o, si se crea con un solo
     * texto, siempre lo mismo. Cuenta cuántas veces se le pregunta.
     */
    private static class FakeStore extends StoreClient {
        final AtomicInteger calls = new AtomicInteger();
        final List<String> urls = new CopyOnWriteArrayList<>();
        private final Map<String, String> bodies;

        FakeStore(String body) {
            this(Map.of("", body));
        }

        FakeStore(Map<String, String> bodies) {
            super(RestClient.builder());
            this.bodies = bodies;
        }

        @Override
        Response get(String url, Map<String, String> headers) {
            calls.incrementAndGet();
            urls.add(url);
            String path = url.replace("https://store.steampowered.com/", "");
            return bodies.entrySet().stream()
                    .filter(e -> path.startsWith(e.getKey()))
                    .max(Map.Entry.comparingByKey(Comparator.comparingInt(String::length)))
                    .map(e -> new Response(200, e.getValue()))
                    .orElseThrow();
        }
    }

    private RealSteamSource real(StoreClient store) {
        return new RealSteamSource(null, store, catalog, json);
    }

    @Test
    void lasEtiquetasSeGuardanEnLaBaseYSobrevivenAUnReinicio() {
        FakeStore store = new FakeStore(TAGS_PAGE.replace("APPID", "990001"));
        assertThat(real(store).tags("990001")).containsExactly("Roguelike", "Cozy", "Pixel Graphics");

        // "Reinicio": otra instancia sin nada en memoria y con una tienda que no debería usarse.
        FakeStore unused = new FakeStore("");
        RealSteamSource afterRestart = real(unused);
        assertThat(afterRestart.knownTags("990001")).contains(List.of("Roguelike", "Cozy", "Pixel Graphics"));
        assertThat(afterRestart.tags("990001")).containsExactly("Roguelike", "Cozy", "Pixel Graphics");
        assertThat(unused.calls).hasValue(0);
        assertThat(store.calls).hasValue(1);
    }

    @Test
    void unaListaVaciaNoSeGuardaParaPoderReintentar() {
        FakeStore store = new FakeStore("<html>página sin etiquetas</html>");
        RealSteamSource steam = real(store);

        assertThat(steam.tags("990002")).isEmpty();
        assertThat(steam.knownTags("990002")).isEmpty();
        steam.tags("990002");
        assertThat(store.calls).hasValue(2);
    }

    @Test
    void laFichaDeLaTiendaSeGuardaConNombreImagenYTipo() {
        FakeStore store = new FakeStore("""
                {"990003": {"success": true, "data": {"type": "game", "name": "Mundo Infinito",
                  "header_image": "https://example.com/990003.jpg", "categories": [{"id": 1}, {"id": 20}]}}}
                """);
        assertThat(real(store).storeInfo("990003")).isEqualTo(new StoreInfo(true, true, "MMO"));

        FakeStore unused = new FakeStore("");
        assertThat(real(unused).storeInfo("990003")).isEqualTo(new StoreInfo(true, true, "MMO"));
        assertThat(unused.calls).hasValue(0);
        assertThat(jdbc.queryForMap("select name, header_image, app_type from game where appid = 990003"))
                .containsEntry("NAME", "Mundo Infinito")
                .containsEntry("HEADER_IMAGE", "https://example.com/990003.jpg")
                .containsEntry("APP_TYPE", "game");
    }

    @Test
    void unJuegoQueLaTiendaNoConoceTambienSeRecuerda() {
        FakeStore store = new FakeStore("{\"990004\": {\"success\": false}}");
        assertThat(real(store).storeInfo("990004")).isEqualTo(new StoreInfo(false, null, null));
        assertThat(catalog.storeInfo(990004)).contains(new StoreInfo(false, null, null));
    }

    @Test
    void cambiarLasEtiquetasRespetaElOrdenYNoRepiteEtiquetas() {
        catalog.saveTags(990005, List.of("Puzzle", "Relaxing", "Cute"));
        catalog.saveTags(990005, List.of("Cute", "Puzzle")); // reordenadas: no debe chocar con la clave primaria

        assertThat(catalog.tags(990005)).contains(List.of("Cute", "Puzzle"));
        assertThat(jdbc.queryForObject("select count(*) from tag where name = 'Cute'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from game_tag where appid = 990005", Integer.class)).isEqualTo(2);
    }

    @Test
    void enriquecerPideFichaEtiquetasYResenasAunqueYaSeConozcan() {
        FakeStore store = new FakeStore(Map.of(
                "api/appdetails", "{\"990007\": {\"success\": true, \"data\": {\"name\": \"Granja\", \"categories\": [{\"id\": 2}]}}}",
                "app/", TAGS_PAGE.replace("APPID", "990007"),
                "appreviews/", """
                        {"success": 1, "query_summary": {"num_reviews": 0, "review_score": 8,
                          "total_positive": 1900, "total_negative": 100, "total_reviews": 2000}, "reviews": []}"""));
        RealSteamSource steam = real(store);
        steam.enrich("990007");
        steam.enrich("990007"); // la segunda vez vuelve a preguntar: es para refrescar datos antiguos

        assertThat(store.calls).hasValue(6);
        assertThat(store.urls.get(2)).contains("appreviews/990007?json=1&num_per_page=0").contains("language=all");
        assertThat(steam.knownTags("990007")).contains(List.of("Roguelike", "Cozy", "Pixel Graphics"));
        assertThat(steam.knownReviews("990007")).contains(new Reviews(1900, 100));
        assertThat(steam.storeInfo("990007")).isEqualTo(new StoreInfo(true, false, ""));
    }

    @Test
    void siLaTiendaNoConoceElJuegoNoPideNadaMas() {
        FakeStore store = new FakeStore("{\"990008\": {\"success\": false}}");
        real(store).enrich("990008");
        assertThat(store.calls).hasValue(1);
        assertThat(catalog.storeInfo(990008)).contains(new StoreInfo(false, null, null));
    }

    @Test
    void lasResenasSoloSeAceptanSiLaRespuestaEsBuena() {
        assertThat(RealSteamSource.reviews("{\"success\": 2}", json)).isEmpty();
        assertThat(RealSteamSource.reviews("<html>error</html>", json)).isEmpty();
        assertThat(RealSteamSource.reviews("{\"success\": 1, \"query_summary\": {\"total_positive\": 5, \"total_negative\": 0}}", json))
                .contains(new Reviews(5, 0));
    }

    @Test
    void elCatalogoFalsoSeVuelcaAlArrancarYHaceDeTienda() {
        // Stray: está en catalog.json pero no en ninguna biblioteca, así que el enriquecimiento no lo toca. Aun así
        // ya está en la base de datos: el catálogo falso se vuelca entero al arrancar (para el recomendador por
        // contenido), con las etiquetas por votos y las reseñas tal como están en catalog.json
        FakeSteamSource fake = new FakeSteamSource(json, catalog);
        assertThat(fake.knownTags("1332010").orElseThrow()).startsWith("Cats", "Adventure", "Atmospheric");
        assertThat(fake.knownReviews("1332010")).contains(new Reviews(85000, 3500));
        fake.enrich("1"); // no está en catalog.json: la "tienda" no lo conoce
        assertThat(fake.storeInfo("1").known()).isFalse();
        assertThat(fake.knownTags("1")).isEmpty();
    }

    /** Del catálogo solo se recomiendan juegos (type=game) con bastantes reseñas, que no tengas y que compartan etiquetas. */
    @Test
    void losCandidatosPorContenidoSonJuegosConocidos() {
        String tag = "Etiqueta de prueba del contenido";
        game(990101, "game", 600, tag);  // sí
        game(990102, "game", 499, tag);  // pocas reseñas
        game(990103, "music", 5000, tag); // no es un juego
        game(990104, "game", 5000, "Otra etiqueta"); // no comparte etiquetas
        game(990105, "game", 5000, tag); // ya lo tiene
        jdbc.update("insert into profile (steamid) values ('76561198099999101')");
        jdbc.update("insert into owned_game (steamid, appid, name, minutes, last_played) values ('76561198099999101', 990105, 'x', 0, 0)");

        assertThat(catalog.contentCandidates("76561198099999101", List.of(tag), 500, 10))
                .extracting(AppName::appid).containsExactly(990101L);
        assertThat(catalog.contentCandidates("76561198099999101", List.of(), 500, 10)).isEmpty();
    }

    private void game(long appid, String type, long reviews, String tag) {
        catalog.saveStore(appid, new StoreInfo(true, false, ""), "Juego " + appid, null, type, null);
        catalog.saveReviews(appid, new Reviews(reviews, 0));
        catalog.saveTags(appid, List.of(tag));
    }

    @Test
    void laBaseDeDatosNoAdmiteEtiquetasDeUnJuegoQueNoExiste() {
        catalog.saveTags(990006, List.of("Indie"));
        long indie = jdbc.queryForObject("select id from tag where name = 'Indie'", Long.class);

        assertThatThrownBy(() -> jdbc.update("insert into game_tag (appid, tag_id, sort_order) values (990099, ?, 0)", indie))
                .isInstanceOf(DataIntegrityViolationException.class);
        // y al borrar un juego se van sus etiquetas (on delete cascade)
        jdbc.update("delete from game where appid = 990006");
        assertThat(jdbc.queryForObject("select count(*) from game_tag where appid = 990006", Integer.class)).isZero();
    }
}

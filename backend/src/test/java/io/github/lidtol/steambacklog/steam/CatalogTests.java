package io.github.lidtol.steambacklog.steam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.lidtol.steambacklog.steam.SteamSource.Reviews;
import io.github.lidtol.steambacklog.steam.SteamSource.StoreInfo;
import java.util.List;
import java.util.Map;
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
            <span>95% of the 2,000 user reviews for this game are positive.</span>
            <span>80% of the 100 user reviews in the last 30 days are positive.</span>
            """;

    @Autowired
    GameCatalog catalog;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcTemplate jdbc;

    /** Tienda falsa: responde siempre lo mismo y cuenta cuántas veces se le pregunta. */
    private static class FakeStore extends StoreClient {
        final AtomicInteger calls = new AtomicInteger();
        private final String body;

        FakeStore(String body) {
            super(RestClient.builder());
            this.body = body;
        }

        @Override
        Response get(String url, Map<String, String> headers) {
            calls.incrementAndGet();
            return new Response(200, body);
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
        // de las dos cifras de la página se queda con la del total (2.000 reseñas, 95 % positivas)
        assertThat(afterRestart.knownReviews("990001")).contains(new Reviews(1900, 100));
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
    void elCatalogoFalsoSeVuelcaALaBaseUnaSolaVez() {
        int games = jdbc.queryForObject("select count(*) from game", Integer.class);
        int links = jdbc.queryForObject("select count(*) from game_tag", Integer.class);

        FakeSteamSource again = new FakeSteamSource(json, catalog); // como un segundo arranque con la misma base

        assertThat(jdbc.queryForObject("select count(*) from game", Integer.class)).isEqualTo(games);
        assertThat(jdbc.queryForObject("select count(*) from game_tag", Integer.class)).isEqualTo(links);
        // Hades: etiquetas por votos y reseñas tal como están en catalog.json
        assertThat(again.knownTags("1145360").orElseThrow()).startsWith("Roguelike", "Action", "Hack and Slash");
        assertThat(again.knownReviews("1145360")).contains(new Reviews(260000, 4500));
        assertThat(again.knownTags("1")).isEmpty();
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

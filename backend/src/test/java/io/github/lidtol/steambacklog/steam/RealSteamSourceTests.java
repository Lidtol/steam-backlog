package io.github.lidtol.steambacklog.steam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import io.github.lidtol.steambacklog.exception.ApiException;
import io.github.lidtol.steambacklog.steam.SteamSource.Achievements;
import io.github.lidtol.steambacklog.steam.SteamSource.Game;
import io.github.lidtol.steambacklog.steam.SteamSource.Reviews;
import io.github.lidtol.steambacklog.steam.SteamSource.StoreInfo;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * La integración con Steam de verdad (Web API y tienda), sin red: {@link MockRestServiceServer} hace de Steam y
 * responde con las respuestas guardadas en src/test/resources/fixtures. Se usan los {@link SteamApi} y
 * {@link StoreClient} reales, así que se prueba todo el camino: la URL que se pide, cómo se trata cada código de
 * error y cómo se lee el JSON o el HTML. Si Steam cambia el formato, se guarda la respuesta nueva en fixtures y se
 * arregla el código hasta que esto pase.
 * <p>
 * Usa su propia base de datos en memoria: el juego de los fixtures (Hades) también está en el catálogo falso, y así
 * lo que se guarda aquí no cambia lo que ven los demás tests.
 */
@SpringBootTest(properties = {
        "steam.api-key=",
        "spring.datasource.url=jdbc:h2:mem:real_steam_source;MODE=MySQL;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("offline")
class RealSteamSourceTests {

    private static final String API = "https://api.steampowered.com/";
    private static final String STORE = "https://store.steampowered.com/";
    private static final String USER = "76561198000000001";
    private static final String HADES = "1145360";

    @Autowired
    GameCatalog catalog;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcTemplate jdbc;

    private MockRestServiceServer steam;
    private RealSteamSource source;

    @BeforeEach
    void fakeSteam() {
        // Los dos clientes salen del mismo builder, así que un solo servidor falso atiende la Web API y la tienda.
        // Cada test crea un StoreClient nuevo: el ritmo de la cola (1,6 s entre peticiones) empieza de cero.
        RestClient.Builder http = RestClient.builder();
        steam = MockRestServiceServer.bindTo(http).build();
        source = new RealSteamSource(new SteamApi("clave-de-prueba", http, json), new StoreClient(http), catalog, json);
    }

    @AfterEach
    void everyRequestWasMade() {
        steam.verify();
    }

    private static String fixture(String name) throws IOException {
        try (InputStream in = new ClassPathResource("fixtures/" + name).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // --- Web API (api.steampowered.com) ---

    @Test
    void unNombrePersonalizadoSeConvierteEnSteamId() {
        steam.expect(requestTo(startsWith(API + "ISteamUser/ResolveVanityURL/v1/")))
                .andExpect(queryParam("vanityurl", "meowtester"))
                .andExpect(queryParam("key", "clave-de-prueba"))
                .andRespond(withSuccess("{\"response\": {\"steamid\": \"" + USER + "\", \"success\": 1}}",
                        MediaType.APPLICATION_JSON));
        assertThat(source.resolveVanity("meowtester")).contains(USER);
    }

    /** Steam responde 200 con success=42 si el nombre no existe. */
    @Test
    void unNombreQueNoExisteDaVacio() {
        steam.expect(requestTo(startsWith(API + "ISteamUser/ResolveVanityURL/v1/")))
                .andRespond(withSuccess("{\"response\": {\"success\": 42, \"message\": \"No match\"}}",
                        MediaType.APPLICATION_JSON));
        assertThat(source.resolveVanity("nadie-se-llama-asi")).isEmpty();
    }

    @Test
    void siSteamFallaAlResolverElNombreEsUn502() {
        steam.expect(requestTo(startsWith(API + "ISteamUser/ResolveVanityURL/v1/")))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThatThrownBy(() -> source.resolveVanity("meowtester"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(502));
    }

    @Test
    void elNombreDelPerfilSaleDelResumenYSiFallaNoPasaNada() {
        steam.expect(requestTo(startsWith(API + "ISteamUser/GetPlayerSummaries/v2/")))
                .andExpect(queryParam("steamids", USER))
                .andRespond(withSuccess("{\"response\": {\"players\": [{\"steamid\": \"" + USER
                        + "\", \"personaname\": \"Meow\"}]}}", MediaType.APPLICATION_JSON));
        steam.expect(requestTo(startsWith(API + "ISteamUser/GetPlayerSummaries/v2/")))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(source.personaName(USER)).contains("Meow");
        assertThat(source.personaName(USER)).isEmpty(); // solo es para saludar: no se convierte en error
    }

    @Test
    void laBibliotecaTraeMinutosYUltimaPartida() throws IOException {
        steam.expect(requestTo(startsWith(API + "IPlayerService/GetOwnedGames/v1/")))
                .andExpect(queryParam("steamid", USER))
                .andExpect(queryParam("include_appinfo", "1"))
                .andExpect(queryParam("include_played_free_games", "1"))
                .andRespond(withSuccess(fixture("steam-biblioteca.json"), MediaType.APPLICATION_JSON));

        assertThat(source.ownedGames(USER)).contains(List.of(
                new Game(1145360, "Hades", 3120, 1730000000),
                new Game(620, "Portal 2", 610, 1600000000),
                new Game(440, "Team Fortress 2", 0, 0)));
    }

    /** Un perfil privado responde 200 con "response" vacío, sin lista de juegos. */
    @Test
    void unaBibliotecaPrivadaDaVacio() {
        steam.expect(requestTo(startsWith(API + "IPlayerService/GetOwnedGames/v1/")))
                .andRespond(withSuccess("{\"response\": {}}", MediaType.APPLICATION_JSON));
        assertThat(source.ownedGames(USER)).isEmpty();
    }

    @Test
    void siSteamNoDaJsonEsUn502() {
        steam.expect(requestTo(startsWith(API + "IPlayerService/GetOwnedGames/v1/")))
                .andRespond(withSuccess("<html>Mantenimiento</html>", MediaType.TEXT_HTML));
        assertThatThrownBy(() -> source.ownedGames(USER))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(502));
    }

    @Test
    void losLogrosSeCuentan() throws IOException {
        steam.expect(requestTo(startsWith(API + "ISteamUserStats/GetPlayerAchievements/v1/")))
                .andExpect(queryParam("steamid", USER))
                .andExpect(queryParam("appid", HADES))
                .andRespond(withSuccess(fixture("steam-logros.json"), MediaType.APPLICATION_JSON));
        assertThat(source.achievements(USER, HADES)).isEqualTo(new Achievements(4, 2));
    }

    @Test
    void unJuegoSinLogrosTieneCero() {
        steam.expect(requestTo(startsWith(API + "ISteamUserStats/GetPlayerAchievements/v1/")))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"playerstats\": {\"error\": \"Requested app has no stats\", \"success\": false}}"));
        assertThat(source.achievements(USER, "440")).isEqualTo(new Achievements(0, 0));
    }

    @Test
    void conLosLogrosPrivadosSeExplicaQueHacer() {
        steam.expect(requestTo(startsWith(API + "ISteamUserStats/GetPlayerAchievements/v1/")))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"playerstats\": {\"error\": \"Profile is not public\", \"success\": false}}"));
        assertThatThrownBy(() -> source.achievements(USER, HADES))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(403);
                    assertThat(e.getMessage()).contains("No puedo ver tus logros").contains(SteamSource.PRIVATE);
                });
    }

    /** Otro 400 (no el de "no stats") no se puede confundir con "sin logros": se guardaría como 0 para siempre. */
    @Test
    void otroErrorDeLogrosEsUn502ConElDetalleDeSteam() {
        steam.expect(requestTo(startsWith(API + "ISteamUserStats/GetPlayerAchievements/v1/")))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"playerstats\": {\"error\": \"Invalid SteamID\", \"success\": false}}"));
        assertThatThrownBy(() -> source.achievements(USER, HADES))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(502);
                    assertThat(e.getMessage()).isEqualTo("Steam respondió 400: Invalid SteamID");
                });
    }

    @Test
    void losAmigosSonSusSteamId() throws IOException {
        steam.expect(requestTo(startsWith(API + "ISteamUser/GetFriendList/v1/")))
                .andExpect(queryParam("steamid", USER))
                .andExpect(queryParam("relationship", "friend"))
                .andRespond(withSuccess(fixture("steam-amigos.json"), MediaType.APPLICATION_JSON));
        assertThat(source.friends(USER)).containsExactly("76561198000000002", "76561198000000003");
    }

    @Test
    void unaListaDeAmigosPrivadaEsComoNoTenerAmigos() {
        steam.expect(requestTo(startsWith(API + "ISteamUser/GetFriendList/v1/")))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("<html>Unauthorized</html>"));
        assertThat(source.friends(USER)).isEmpty();
    }

    // --- Tienda (store.steampowered.com) ---

    /**
     * Las tres peticiones del enriquecimiento, en orden, con lo que la tienda devuelve de verdad: la ficha (JSON), la
     * página del juego (HTML, de ahí salen las etiquetas) y el resumen de reseñas (JSON). Tarda unos 3 s: la cola
     * de la tienda deja 1,6 s entre peticiones.
     */
    @Test
    void enriquecerLeeFichaEtiquetasYResenasDeLaTienda() throws IOException {
        steam.expect(requestTo(STORE + "api/appdetails?appids=" + HADES + "&l=english"))
                .andRespond(withSuccess(fixture("tienda-appdetails.json"), MediaType.APPLICATION_JSON));
        steam.expect(requestTo(STORE + "app/" + HADES + "/?l=english"))
                // sin la cookie de edad, los juegos para adultos devuelven una página de aviso sin etiquetas
                .andExpect(header("Cookie", containsString("birthtime=")))
                .andExpect(header("Cookie", containsString("wants_mature_content=1")))
                .andRespond(withSuccess(fixture("tienda-pagina-juego.html"), MediaType.TEXT_HTML));
        steam.expect(requestTo(startsWith(STORE + "appreviews/" + HADES + "?json=1&num_per_page=0")))
                .andExpect(queryParam("language", "all"))
                .andExpect(queryParam("purchase_type", "all"))
                .andRespond(withSuccess(fixture("tienda-resenas.json"), MediaType.APPLICATION_JSON));

        source.enrich(HADES);

        long appid = Long.parseLong(HADES);
        // un jugador (categoría 2) y sin MMO: tiene final
        assertThat(catalog.storeInfo(appid)).contains(new StoreInfo(true, false, ""));
        assertThat(catalog.tags(appid).orElseThrow())
                .hasSize(StoreTagScraper.MAX_TAGS)
                .startsWith("Action Roguelike", "Action", "Roguelike");
        assertThat(catalog.reviews(appid)).contains(new Reviews(259871, 4912));
        assertThat(jdbc.queryForMap("select name, header_image, app_type, achievements_total from game where appid = ?", appid))
                .containsEntry("NAME", "Hades")
                .containsEntry("APP_TYPE", "game")
                .containsEntry("ACHIEVEMENTS_TOTAL", 49)
                .hasEntrySatisfying("HEADER_IMAGE", url -> assertThat((String) url).endsWith("/1145360/header.jpg"));
    }

    @Test
    void unaFichaSinCategoriasDeUnJugadorYConMultijugadorNoTieneFinal() {
        steam.expect(requestTo(startsWith(STORE + "api/appdetails")))
                .andRespond(withSuccess("""
                        {"990201": {"success": true, "data": {"type": "game", "name": "Solo Online",
                          "categories": [{"id": 1}, {"id": 36}], "genres": [{"id": "1"}]}}}""",
                        MediaType.APPLICATION_JSON));
        assertThat(source.storeInfo("990201")).isEqualTo(new StoreInfo(true, true, "solo multijugador"));
    }

    @Test
    void unaFichaQueNoEsJsonEsUn502() {
        steam.expect(requestTo(startsWith(STORE + "api/appdetails")))
                .andRespond(withSuccess("<html>Error</html>", MediaType.TEXT_HTML));
        assertThatThrownBy(() -> source.storeInfo("990202"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(502));
    }

    /** La página del aviso de edad o de "no disponible en tu región" no trae etiquetas: no se guarda nada. */
    @Test
    void unaPaginaSinEtiquetasNoSeGuarda() {
        steam.expect(requestTo(STORE + "app/990203/?l=english"))
                .andRespond(withSuccess("<html><body>This item is currently unavailable in your region</body></html>",
                        MediaType.TEXT_HTML));
        assertThat(source.tags("990203")).isEmpty();
        assertThat(catalog.tags(990203)).isEmpty();
    }

    @Test
    void lasEtiquetasSeLeenDeLosEnlacesSiNoEstaLaListaCompleta() throws IOException {
        steam.expect(requestTo(STORE + "app/990204/?l=english"))
                .andRespond(withSuccess(fixture("tienda-solo-enlaces.html"), MediaType.TEXT_HTML));
        assertThat(source.tags("990204"))
                .containsExactly("Precision Platformer", "Great Soundtrack", "Pixel Graphics", "Rock & Roll");
    }
}

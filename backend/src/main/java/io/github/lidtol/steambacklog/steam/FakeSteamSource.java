package io.github.lidtol.steambacklog.steam;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Steam de mentira para trabajar sin internet ni clave de API (perfil {@code offline}).
 * Los datos están en resources/fake-steam:
 * <ul>
 *   <li>players.json: cuentas de prueba, su nombre personalizado (vanity) y sus amigos.</li>
 *   <li>owned-games.json: bibliotecas con la forma de GetOwnedGames.</li>
 *   <li>catalog.json: juegos con etiquetas y votos, con la forma de SteamSpy appdetails. Hace de tienda: se lee juego
 *   a juego (sobre todo desde el enriquecimiento en segundo plano) y se guarda en {@link GameCatalog}, igual que hace
 *   la versión real con la tienda. Además se vuelca entero al arrancar (ver {@link #loadCatalog()}).</li>
 * </ul>
 * Los appid y nombres son reales, pero horas, votos, precios y fechas de última partida son inventados. Para añadir juegos o
 * cuentas, edita los JSON manteniendo el formato.
 */
@Component
@Profile("offline")
public class FakeSteamSource implements SteamSource {

    /** Etiquetas que delatan un juego sin final. "Multiplayer" no vale: la llevan también juegos con historia. */
    private static final Map<String, String> ENDLESS_TAGS = Map.of(
            "Massively Multiplayer", "MMO",
            "MMO", "MMO",
            "MMORPG", "MMO",
            "Competitive", "solo multijugador",
            "MOBA", "solo multijugador",
            "Team-Based", "solo multijugador");

    /** Minutos jugados con los que un juego sale con todos los logros (100 h). */
    private static final double FULL_ACHIEVEMENTS_MINUTES = 6000;

    private final JsonNode players;
    private final JsonNode ownedGames;
    /** La "tienda": catalog.json. */
    private final JsonNode store;
    private final GameCatalog catalog;

    FakeSteamSource(JsonMapper json, GameCatalog catalog) {
        this.players = read(json, "fake-steam/players.json");
        this.ownedGames = read(json, "fake-steam/owned-games.json");
        this.store = read(json, "fake-steam/catalog.json");
        this.catalog = catalog;
    }

    /**
     * Como la versión real: guarda en el catálogo la ficha, las etiquetas y las reseñas que da la "tienda". Un juego
     * que no está en catalog.json es uno que la tienda no conoce.
     */
    @Override
    public void enrich(String appid) {
        long id = Long.parseLong(appid);
        JsonNode game = store.path(appid);
        if (game.isMissingNode()) {
            catalog.saveStore(id, new StoreInfo(false, null, null), null, null, null, null);
            return;
        }
        // "type" como en appdetails; los del catálogo falso que no lo traen son juegos
        catalog.saveStore(id, storeInfo(game), game.path("name").asString(null), null, game.path("type").asString("game"),
                achievementsTotal(id));
        List<String> tags = tags(game);
        if (!tags.isEmpty()) catalog.saveTags(id, tags);
        catalog.saveReviews(id, new Reviews(game.path("positive").asLong(), game.path("negative").asLong()));
    }

    /**
     * Mete todo catalog.json en la base de datos al arrancar, como un servidor que lleva tiempo en marcha y ya ha
     * enriquecido los juegos de muchos usuarios. Sin esto el recomendador por contenido no tendría de dónde sacar
     * juegos para la primera cuenta que entra (por ejemplo «nuevo», que no tiene amigos ni vecinos). Son unos
     * 60 juegos, así que tarda poco.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void loadCatalog() {
        store.properties().forEach(e -> enrich(e.getKey()));
    }

    @Override
    public Optional<String> resolveVanity(String vanity) {
        return players.properties().stream()
                .filter(p -> p.getValue().path("vanity").asString("").equalsIgnoreCase(vanity))
                .map(Map.Entry::getKey)
                .findFirst();
    }

    /** Cuentas de prueba (SteamID64 → nombre personalizado), para la pantalla de inicio de sesión falsa. */
    public Map<String, String> accounts() {
        Map<String, String> out = new LinkedHashMap<>();
        players.properties().forEach(p -> out.put(p.getKey(), p.getValue().path("vanity").asString(p.getKey())));
        return out;
    }

    @Override
    public Optional<String> personaName(String steamid) {
        return Optional.ofNullable(accounts().get(steamid));
    }

    @Override
    public Optional<List<Game>> ownedGames(String steamid) {
        // Como la API real: un perfil privado (o desconocido) responde "response": {} sin "games".
        JsonNode games = ownedGames.path(steamid).path("response").path("games");
        if (!games.isArray()) return Optional.empty();
        List<Game> out = new ArrayList<>();
        for (JsonNode g : games) {
            long appid = g.path("appid").asLong(), minutes = g.path("playtime_forever").asLong();
            out.add(new Game(appid, g.path("name").asString(), minutes, lastPlayed(steamid, appid, minutes)));
        }
        return Optional.of(out);
    }

    /**
     * Última partida inventada pero estable durante el día: entre hoy y hace unos dos años, según el juego y la
     * cuenta. Los juegos sin horas no se han jugado nunca (0, como en Steam).
     */
    static long lastPlayed(String steamid, long appid, long minutes) {
        if (minutes == 0) return 0;
        long daysAgo = Math.floorMod(appid * 7919 + Long.parseLong(steamid.substring(steamid.length() - 4)) * 104729, 730);
        return Instant.now().truncatedTo(ChronoUnit.DAYS).minus(Duration.ofDays(daysAgo)).getEpochSecond();
    }

    /**
     * Inventados pero estables: el total depende del appid y los conseguidos crecen con las horas jugadas,
     * de modo que los juegos con 100 h o más salen completos (y cuentan como pasados si tienen final).
     */
    @Override
    public Achievements achievements(String steamid, String appid) {
        long minutes = 0;
        for (JsonNode g : ownedGames.path(steamid).path("response").path("games")) {
            if (g.path("appid").asString().equals(appid)) minutes = g.path("playtime_forever").asLong();
        }
        int total = achievementsTotal(Long.parseLong(appid));
        int achieved = (int) Math.round(total * Math.min(1, minutes / FULL_ACHIEVEMENTS_MINUTES));
        return new Achievements(total, achieved);
    }

    /** Todos los juegos de la tienda falsa tienen logros: entre 10 y 50, según el appid. */
    static int achievementsTotal(long appid) {
        return 10 + (int) (appid % 41);
    }

    /** Lo guardado o, si nunca se ha preguntado, lo que diga la "tienda" (y se guarda, como en la versión real). */
    @Override
    public StoreInfo storeInfo(String appid) {
        return catalog.storeInfo(Long.parseLong(appid)).orElseGet(() -> {
            enrich(appid);
            return catalog.storeInfo(Long.parseLong(appid)).orElseThrow();
        });
    }

    /** El catálogo falso no trae las categorías de la tienda, así que se deduce de las etiquetas. */
    private static StoreInfo storeInfo(JsonNode game) {
        Collection<String> tags = game.path("tags").propertyNames();
        String reason = ENDLESS_TAGS.entrySet().stream()
                .filter(e -> tags.contains(e.getKey()))
                .map(Map.Entry::getValue)
                .sorted() // "MMO" antes que "solo multijugador"
                .findFirst()
                .orElse("");
        return new StoreInfo(true, !reason.isEmpty(), reason);
    }

    @Override
    public List<String> friends(String steamid) {
        List<String> out = new ArrayList<>();
        for (JsonNode f : players.path(steamid).path("friends")) out.add(f.asString());
        return out;
    }

    @Override
    public List<Player> players(Collection<String> steamids) {
        List<Player> out = new ArrayList<>();
        for (String id : steamids) {
            JsonNode p = players.path(id);
            if (p.isMissingNode()) continue; // como Steam: un perfil que no existe no sale
            out.add(new Player(id, p.path("personaname").asString(""), p.path("avatarfull").asString("")));
        }
        return out;
    }

    @Override
    public Optional<List<String>> knownTags(String appid) {
        return catalog.tags(Long.parseLong(appid));
    }

    @Override
    public Optional<Reviews> knownReviews(String appid) {
        return catalog.reviews(Long.parseLong(appid));
    }

    @Override
    public List<String> tags(String appid) {
        return catalog.tags(Long.parseLong(appid)).orElseGet(() -> {
            enrich(appid);
            return catalog.tags(Long.parseLong(appid)).orElse(List.of());
        });
    }

    /** Las 10 etiquetas más votadas del catálogo, como las da la tienda. */
    private static List<String> tags(JsonNode game) {
        return game.path("tags").properties().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, JsonNode> t) -> t.getValue().asInt()).reversed())
                .limit(10)
                .map(Map.Entry::getKey)
                .toList();
    }

    private static JsonNode read(JsonMapper json, String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return json.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException("No se puede leer " + path, e);
        }
    }
}

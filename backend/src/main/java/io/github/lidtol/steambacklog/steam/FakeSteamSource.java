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
import org.springframework.context.annotation.Profile;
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
 *   <li>catalog.json: juegos con etiquetas y votos, con la forma de SteamSpy appdetails. Al arrancar se vuelca a la
 *   base de datos ({@link GameCatalog}) y desde ahí se lee, igual que lo que la versión real lee de la tienda.</li>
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
    private final GameCatalog catalog;

    FakeSteamSource(JsonMapper json, GameCatalog catalog) {
        this.players = read(json, "fake-steam/players.json");
        this.ownedGames = read(json, "fake-steam/owned-games.json");
        this.catalog = catalog;
        load(read(json, "fake-steam/catalog.json"));
    }

    /**
     * Vuelca el catálogo falso a la base de datos: solo los juegos que aún no estén, para no repetir trabajo si la
     * base ya los tiene (H2 en memoria se comparte entre los contextos de los tests).
     */
    private void load(JsonNode games) {
        games.properties().forEach(e -> {
            long appid = Long.parseLong(e.getKey());
            if (catalog.contains(appid)) return;
            JsonNode game = e.getValue();
            catalog.saveStore(appid, storeInfo(game), game.path("name").asString(null), null, "game");
            catalog.saveReviews(appid, new Reviews(game.path("positive").asLong(), game.path("negative").asLong()));
            List<String> tags = tags(game);
            if (!tags.isEmpty()) catalog.saveTags(appid, tags);
        });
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
        int total = 10 + (int) (Long.parseLong(appid) % 41);
        int achieved = (int) Math.round(total * Math.min(1, minutes / FULL_ACHIEVEMENTS_MINUTES));
        return new Achievements(total, achieved);
    }

    @Override
    public StoreInfo storeInfo(String appid) {
        return catalog.storeInfo(Long.parseLong(appid)).orElse(new StoreInfo(false, null, null));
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
    public Optional<List<String>> knownTags(String appid) {
        return catalog.tags(Long.parseLong(appid));
    }

    @Override
    public Optional<Reviews> knownReviews(String appid) {
        return catalog.reviews(Long.parseLong(appid));
    }

    @Override
    public List<String> tags(String appid) {
        return catalog.tags(Long.parseLong(appid)).orElse(List.of());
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

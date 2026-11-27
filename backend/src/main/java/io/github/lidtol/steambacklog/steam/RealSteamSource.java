package io.github.lidtol.steambacklog.steam;

import io.github.lidtol.steambacklog.exception.ApiException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Steam de verdad: Web API (con clave) y tienda (con ritmo controlado; lo leído se guarda en {@link GameCatalog}). */
@Component
@Profile("!offline")
public class RealSteamSource implements SteamSource {

    private static final Pattern NO_STATS = Pattern.compile("no stats", Pattern.CASE_INSENSITIVE);
    private static final int SUMMARIES_PER_CALL = 100;

    private final SteamApi steam;
    private final StoreClient storeClient;
    private final GameCatalog catalog;
    private final JsonMapper json;

    RealSteamSource(SteamApi steam, StoreClient storeClient, GameCatalog catalog, JsonMapper json) {
        this.steam = steam;
        this.storeClient = storeClient;
        this.catalog = catalog;
        this.json = json;
    }

    @Override
    public Optional<String> resolveVanity(String vanity) {
        try {
            JsonNode response = steam.get("ISteamUser/ResolveVanityURL/v1", Map.of("vanityurl", vanity)).path("response");
            if (response.path("success").asInt() != 1) return Optional.empty();
            return Optional.of(response.path("steamid").asString());
        } catch (SteamApi.SteamError e) {
            throw new ApiException(502, e.getMessage());
        }
    }

    @Override
    public Optional<String> personaName(String steamid) {
        try {
            JsonNode players = steam.get("ISteamUser/GetPlayerSummaries/v2", Map.of("steamids", steamid))
                    .path("response").path("players");
            String name = players.path(0).path("personaname").asString("");
            return name.isBlank() ? Optional.empty() : Optional.of(name);
        } catch (SteamApi.SteamError | ApiException e) {
            return Optional.empty(); // solo es para saludar: no merece un error
        }
    }

    @Override
    public Optional<List<Game>> ownedGames(String steamid) {
        try {
            JsonNode games = steam.get("IPlayerService/GetOwnedGames/v1", Map.of(
                    "steamid", steamid,
                    "include_appinfo", "1",
                    "include_played_free_games", "1")).path("response").path("games");
            if (!games.isArray()) return Optional.empty();
            List<Game> out = new ArrayList<>();
            for (JsonNode g : games) {
                out.add(new Game(g.path("appid").asLong(), g.path("name").asString(), g.path("playtime_forever").asLong(),
                        g.path("rtime_last_played").asLong()));
            }
            return Optional.of(out);
        } catch (SteamApi.SteamError e) {
            throw new ApiException(502, e.getMessage());
        }
    }

    /**
     * Los juegos sin logros devuelven 400 "Requested app has no stats" en Steam: se tratan como 0 logros.
     * Cualquier otro error se devuelve como error para que el cliente no lo guarde y pueda reintentar.
     */
    @Override
    public Achievements achievements(String steamid, String appid) {
        try {
            JsonNode list = steam.get("ISteamUserStats/GetPlayerAchievements/v1", Map.of("steamid", steamid, "appid", appid))
                    .path("playerstats").path("achievements");
            int total = 0, achieved = 0;
            for (JsonNode a : list) {
                total++;
                if (a.path("achieved").asInt() != 0) achieved++;
            }
            return new Achievements(total, achieved);
        } catch (SteamApi.SteamError e) {
            String detail = e.body == null ? "" : e.body.path("playerstats").path("error").asString("");
            if (e.status == 400 && NO_STATS.matcher(detail).find()) return new Achievements(0, 0);
            if (e.status == 403) throw new ApiException(403, "No puedo ver tus logros. " + PRIVATE);
            throw new ApiException(502, detail.isEmpty() ? e.getMessage() : e.getMessage() + ": " + detail);
        }
    }

    /** Lo guardado en el catálogo o, si nunca se ha preguntado, lo que diga la tienda. */
    @Override
    public StoreInfo storeInfo(String appid) {
        return catalog.storeInfo(Long.parseLong(appid)).orElseGet(() -> fetchStoreInfo(appid));
    }

    /** Lo guardado en el catálogo o, si nunca se han leído, la página del juego. */
    @Override
    public List<String> tags(String appid) {
        return catalog.tags(Long.parseLong(appid)).orElseGet(() -> fetchTags(appid));
    }

    /**
     * Tres peticiones a la tienda (ficha, página y reseñas), todas por la cola de {@link StoreClient}. Si la tienda
     * no conoce el juego no se piden las otras dos: no tendrían nada.
     */
    @Override
    public void enrich(String appid) {
        if (!fetchStoreInfo(appid).known()) return;
        fetchTags(appid);
        fetchReviews(appid).ifPresent(r -> catalog.saveReviews(Long.parseLong(appid), r));
    }

    /**
     * Si tiene final se deduce de las categorías de la tienda (no requiere clave).
     * IDs de Steam: categoría 20 = MMO, 1 = multijugador, 2 = un jugador, 36 = PvP online, 49 = PvP;
     * género 29 = multijugador masivo.
     */
    private StoreInfo fetchStoreInfo(String appid) {
        var r = storeClient.get("https://store.steampowered.com/api/appdetails?appids=" + appid + "&l=english", Map.of());
        JsonNode entry;
        try {
            entry = json.readTree(r.body()).path(appid);
        } catch (JacksonException e) {
            throw new ApiException(502, "Respuesta inesperada de la tienda");
        }
        StoreInfo out = new StoreInfo(false, null, null);
        JsonNode data = entry.path("data");
        if (entry.path("success").asBoolean()) {
            Set<Integer> cats = ids(data.path("categories"));
            Set<Integer> genres = ids(data.path("genres"));
            boolean mmo = cats.contains(20) || genres.contains(29);
            boolean onlineOnly = !cats.contains(2) && (cats.contains(1) || cats.contains(36) || cats.contains(49));
            out = new StoreInfo(true, mmo || onlineOnly, mmo ? "MMO" : onlineOnly ? "solo multijugador" : "");
        }
        // La misma respuesta trae el nombre, la imagen de cabecera, el tipo y los logros: se guardan sin pedir nada más.
        // achievements.total no viene si el juego no tiene logros: entonces son 0 (si la tienda lo conoce)
        Integer achievements = out.known() ? data.path("achievements").path("total").asInt(0) : null;
        catalog.saveStore(Long.parseLong(appid), out, text(data, "name"), text(data, "header_image"), text(data, "type"),
                achievements);
        return out;
    }

    /** Las etiquetas se leen de la página del juego: ver {@link StoreTagScraper}. */
    private List<String> fetchTags(String appid) {
        String html = storeClient.get("https://store.steampowered.com/app/" + appid + "/?l=english",
                Map.of("Cookie", "birthtime=631152001; lastagecheckage=1-0-1990; wants_mature_content=1")).body();
        List<String> tags = StoreTagScraper.tags(html, json);
        // una lista vacía no se guarda: puede ser un fallo de lectura y así se podrá reintentar
        if (!tags.isEmpty()) catalog.saveTags(Long.parseLong(appid), tags);
        return tags;
    }

    /**
     * Reseñas del endpoint JSON de la tienda, sin pedir ninguna (num_per_page=0): solo el resumen. language=all y
     * purchase_type=all para contar todas, no solo las escritas en inglés o las de quien lo compró en Steam.
     */
    private Optional<Reviews> fetchReviews(String appid) {
        var r = storeClient.get("https://store.steampowered.com/appreviews/" + appid
                + "?json=1&num_per_page=0&language=all&purchase_type=all", Map.of());
        return reviews(r.body(), json);
    }

    /** Lee {@code query_summary.total_positive} y {@code total_negative}; vacío si la respuesta no es buena. */
    static Optional<Reviews> reviews(String body, JsonMapper json) {
        try {
            JsonNode root = json.readTree(body);
            JsonNode summary = root.path("query_summary");
            if (root.path("success").asInt() != 1 || !summary.has("total_positive")) return Optional.empty();
            return Optional.of(new Reviews(summary.path("total_positive").asLong(), summary.path("total_negative").asLong()));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    /** Si la lista de amigos es privada, Steam responde 401: se trata como "sin amigos". */
    @Override
    public List<String> friends(String steamid) {
        try {
            JsonNode list = steam.get("ISteamUser/GetFriendList/v1", Map.of("steamid", steamid, "relationship", "friend"))
                    .path("friendslist").path("friends");
            List<String> out = new ArrayList<>();
            for (JsonNode f : list) out.add(f.path("steamid").asString());
            return out;
        } catch (SteamApi.SteamError e) {
            return List.of();
        }
    }

    /**
     * GetPlayerSummaries acepta hasta 100 SteamID por petición: con 60 amigos es una sola llamada en vez de 60.
     * avatarmedium es de 64 px, el tamaño al que se pinta.
     */
    @Override
    public List<Player> players(Collection<String> steamids) {
        List<String> ids = List.copyOf(steamids);
        List<Player> out = new ArrayList<>();
        try {
            for (int from = 0; from < ids.size(); from += SUMMARIES_PER_CALL) {
                String batch = String.join(",", ids.subList(from, Math.min(ids.size(), from + SUMMARIES_PER_CALL)));
                JsonNode players = steam.get("ISteamUser/GetPlayerSummaries/v2", Map.of("steamids", batch))
                        .path("response").path("players");
                for (JsonNode p : players) {
                    out.add(new Player(p.path("steamid").asString(), p.path("personaname").asString(""),
                            p.path("avatarmedium").asString("")));
                }
            }
            return out;
        } catch (SteamApi.SteamError e) {
            throw new ApiException(502, e.getMessage());
        }
    }

    @Override
    public Optional<List<String>> knownTags(String appid) {
        return catalog.tags(Long.parseLong(appid));
    }

    @Override
    public Optional<Reviews> knownReviews(String appid) {
        return catalog.reviews(Long.parseLong(appid));
    }

    private static Set<Integer> ids(JsonNode list) {
        Set<Integer> out = new HashSet<>();
        for (JsonNode n : list) out.add(n.path("id").asInt());
        return out;
    }

    /** Texto de un campo, o null si no viene (para no borrar lo que ya se supiera). */
    private static String text(JsonNode node, String field) {
        String s = node.path(field).asString("");
        return s.isBlank() ? null : s;
    }
}

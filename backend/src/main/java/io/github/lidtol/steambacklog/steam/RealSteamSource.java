package io.github.lidtol.steambacklog.steam;

import io.github.lidtol.steambacklog.exception.ApiException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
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
    private static final Pattern TAG_MODAL = Pattern.compile("InitAppTagModal\\(\\s*\\d+,\\s*(\\[[^\\]]*\\])");
    private static final Pattern TAG_LINK = Pattern.compile("class=\"app_tag\"[^>]*>\\s*([^<]+?)\\s*<");
    /** Resumen de reseñas de la página del juego: "96% of the 1,234 user reviews ... are positive". */
    private static final Pattern REVIEWS = Pattern.compile("(\\d{1,3})% of the ([\\d,]+) user reviews");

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

    /**
     * Se deduce de las categorías de la tienda (no requiere clave).
     * IDs de Steam: categoría 20 = MMO, 1 = multijugador, 2 = un jugador, 36 = PvP online, 49 = PvP;
     * género 29 = multijugador masivo.
     */
    @Override
    public StoreInfo storeInfo(String appid) {
        Optional<StoreInfo> saved = catalog.storeInfo(Long.parseLong(appid));
        if (saved.isPresent()) return saved.get();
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
        // La misma respuesta trae el nombre, la imagen de cabecera y el tipo: se guardan sin pedir nada más.
        catalog.saveStore(Long.parseLong(appid), out, text(data, "name"), text(data, "header_image"), text(data, "type"));
        return out;
    }

    /**
     * No encontré una API oficial documentada para las etiquetas, así que se leen de la página del juego:
     * si Steam cambia esa página, hay que ajustar este bloque.
     */
    @Override
    public List<String> tags(String appid) {
        Optional<List<String>> saved = catalog.tags(Long.parseLong(appid));
        if (saved.isPresent()) return saved.get();
        String html = storeClient.get("https://store.steampowered.com/app/" + appid + "/?l=english",
                Map.of("Cookie", "birthtime=631152001; lastagecheckage=1-0-1990; wants_mature_content=1")).body();
        List<String> tags = new ArrayList<>();
        Matcher modal = TAG_MODAL.matcher(html);
        if (modal.find()) {
            try {
                for (JsonNode t : json.readTree(modal.group(1))) tags.add(t.path("name").asString());
            } catch (JacksonException e) {
                // se prueba el otro método
            }
        }
        if (tags.isEmpty()) {
            Matcher link = TAG_LINK.matcher(html);
            while (link.find()) {
                String t = decode(link.group(1));
                if (!t.equals("+")) tags.add(t);
            }
        }
        tags = List.copyOf(tags.subList(0, Math.min(10, tags.size())));
        if (!tags.isEmpty()) { // una lista vacía no se guarda: puede ser un fallo de lectura y así se podrá reintentar
            catalog.saveTags(Long.parseLong(appid), tags);
            reviews(html).ifPresent(r -> catalog.saveReviews(Long.parseLong(appid), r)); // aprovecha la misma página
        }
        return tags;
    }

    /** La página trae el resumen reciente y el total: se queda con el de más reseñas (el total). */
    private static Optional<Reviews> reviews(String html) {
        Reviews best = null;
        Matcher m = REVIEWS.matcher(html);
        while (m.find()) {
            long total = Long.parseLong(m.group(2).replace(",", ""));
            long positive = Math.round(total * Integer.parseInt(m.group(1)) / 100.0);
            if (best == null || total > best.positive() + best.negative()) best = new Reviews(positive, total - positive);
        }
        return Optional.ofNullable(best);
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

    private static String decode(String s) {
        return s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">");
    }
}

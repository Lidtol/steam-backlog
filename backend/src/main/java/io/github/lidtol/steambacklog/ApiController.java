package io.github.lidtol.steambacklog;

import io.github.lidtol.steambacklog.StoreCache.StoreInfo;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api")
class ApiController {

    record SteamId(String steamid) {}

    record Game(long appid, String name, long minutes) {}

    record Achievements(int total, int achieved) {}

    record Tags(List<String> tags) {}

    private static final Pattern STEAMID = Pattern.compile("^\\d{17}$");
    private static final Pattern APPID = Pattern.compile("^\\d{1,10}$");
    private static final Pattern PROFILE_URL = Pattern.compile("steamcommunity\\.com/profiles/(\\d{17})");
    private static final Pattern VANITY_URL = Pattern.compile("steamcommunity\\.com/id/([^/?#]+)");
    private static final Pattern NO_STATS = Pattern.compile("no stats", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG_MODAL = Pattern.compile("InitAppTagModal\\(\\s*\\d+,\\s*(\\[[^\\]]*\\])");
    private static final Pattern TAG_LINK = Pattern.compile("class=\"app_tag\"[^>]*>\\s*([^<]+?)\\s*<");
    private static final String PRIVATE = "Pon los detalles de juego en público en tu perfil de Steam.";

    private final SteamApi steam;
    private final StoreClient storeClient;
    private final StoreCache cache;
    private final JsonMapper json;

    ApiController(SteamApi steam, StoreClient storeClient, StoreCache cache, JsonMapper json) {
        this.steam = steam;
        this.storeClient = storeClient;
        this.cache = cache;
        this.json = json;
    }

    /** Acepta SteamID64, URL de perfil o nombre personalizado (vanity). */
    @GetMapping("/resolve")
    SteamId resolve(@RequestParam(defaultValue = "") String q) {
        q = q.trim();
        Matcher profile = PROFILE_URL.matcher(q);
        if (profile.find()) return new SteamId(profile.group(1));
        if (STEAMID.matcher(q).matches()) return new SteamId(q);
        Matcher vanityUrl = VANITY_URL.matcher(q);
        String vanity = vanityUrl.find() ? vanityUrl.group(1) : q;
        try {
            JsonNode response = steam.get("ISteamUser/ResolveVanityURL/v1", Map.of("vanityurl", vanity)).path("response");
            if (response.path("success").asInt() != 1) throw new ApiException(404, "No encuentro ese perfil.");
            return new SteamId(response.path("steamid").asString());
        } catch (SteamApi.SteamError e) {
            throw new ApiException(502, e.getMessage());
        }
    }

    @GetMapping("/games")
    List<Game> games(@RequestParam(defaultValue = "") String steamid) {
        checkSteamId(steamid);
        try {
            JsonNode games = steam.get("IPlayerService/GetOwnedGames/v1", Map.of(
                    "steamid", steamid,
                    "include_appinfo", "1",
                    "include_played_free_games", "1")).path("response").path("games");
            if (!games.isArray()) throw new ApiException(403, "Biblioteca vacía o privada. " + PRIVATE);
            List<Game> out = new ArrayList<>();
            for (JsonNode g : games) {
                out.add(new Game(g.path("appid").asLong(), g.path("name").asString(), g.path("playtime_forever").asLong()));
            }
            return out;
        } catch (SteamApi.SteamError e) {
            throw new ApiException(502, e.getMessage());
        }
    }

    /**
     * Los juegos sin logros devuelven 400 "Requested app has no stats" en Steam: se tratan como 0 logros.
     * Cualquier otro error se devuelve como error para que el cliente no lo guarde y pueda reintentar.
     */
    @GetMapping("/achievements")
    Achievements achievements(@RequestParam(defaultValue = "") String steamid, @RequestParam(defaultValue = "") String appid) {
        checkSteamId(steamid);
        if (!APPID.matcher(appid).matches()) throw new ApiException(400, "appid no válido.");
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
     * Sugerencia de "juego sin final" a partir de las categorías de la tienda (no requiere clave).
     * IDs de Steam: categoría 20 = MMO, 1 = multijugador, 2 = un jugador, 36 = PvP online, 49 = PvP;
     * género 29 = multijugador masivo.
     */
    @GetMapping("/storeinfo")
    StoreInfo storeInfo(@RequestParam(defaultValue = "") String appid) {
        String id = digits(appid);
        StoreInfo cached = cache.store.get(id);
        if (cached != null) return cached;
        var r = storeClient.get("https://store.steampowered.com/api/appdetails?appids=" + id + "&l=english", Map.of());
        JsonNode entry;
        try {
            entry = json.readTree(r.body()).path(id);
        } catch (JacksonException e) {
            throw new ApiException(502, "Respuesta inesperada de la tienda");
        }
        StoreInfo out = new StoreInfo(false, null, null);
        if (entry.path("success").asBoolean()) {
            Set<Integer> cats = ids(entry.path("data").path("categories"));
            Set<Integer> genres = ids(entry.path("data").path("genres"));
            boolean mmo = cats.contains(20) || genres.contains(29);
            boolean onlineOnly = !cats.contains(2) && (cats.contains(1) || cats.contains(36) || cats.contains(49));
            out = new StoreInfo(true, mmo || onlineOnly, mmo ? "MMO" : onlineOnly ? "solo multijugador" : "");
        }
        cache.store.put(id, out);
        cache.save();
        return out;
    }

    /**
     * Etiquetas de usuario de Steam (las que se ven en la tienda). No encontré una API oficial documentada,
     * así que se leen de la página del juego: si Steam cambia esa página, hay que ajustar este bloque.
     */
    @GetMapping("/tags")
    Tags tags(@RequestParam(defaultValue = "") String appid) {
        String id = digits(appid);
        List<String> cached = cache.tags.get(id);
        if (cached != null) return new Tags(cached);
        String html = storeClient.get("https://store.steampowered.com/app/" + id + "/?l=english",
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
            cache.tags.put(id, tags);
            cache.save();
        }
        return new Tags(tags);
    }

    private static void checkSteamId(String steamid) {
        if (!STEAMID.matcher(steamid).matches()) throw new ApiException(400, "steamid no válido: deben ser 17 dígitos.");
    }

    private static String digits(String appid) {
        String id = appid.replaceAll("\\D", "");
        if (id.isEmpty()) throw new ApiException(400, "Falta appid");
        return id;
    }

    private static Set<Integer> ids(JsonNode list) {
        Set<Integer> out = new HashSet<>();
        for (JsonNode n : list) out.add(n.path("id").asInt());
        return out;
    }

    private static String decode(String s) {
        return s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">");
    }
}

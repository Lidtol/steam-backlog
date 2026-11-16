package io.github.lidtol.steambacklog;

import io.github.lidtol.steambacklog.SteamSource.Achievements;
import io.github.lidtol.steambacklog.SteamSource.Game;
import io.github.lidtol.steambacklog.SteamSource.StoreInfo;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Valida lo que llega del navegador y se lo pide a Steam (el real o el falso, según el perfil). */
@RestController
@RequestMapping("/api")
class ApiController {

    record SteamId(String steamid) {}

    record Tags(List<String> tags) {}

    private static final Pattern STEAMID = Pattern.compile("^\\d{17}$");
    private static final Pattern APPID = Pattern.compile("^\\d{1,10}$");
    private static final Pattern PROFILE_URL = Pattern.compile("steamcommunity\\.com/profiles/(\\d{17})");
    private static final Pattern VANITY_URL = Pattern.compile("steamcommunity\\.com/id/([^/?#]+)");

    private final SteamSource steam;
    private final Libraries libraries;

    ApiController(SteamSource steam, Libraries libraries) {
        this.steam = steam;
        this.libraries = libraries;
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
        if (vanity.isEmpty()) throw new ApiException(400, "Escribe un SteamID64, una URL de perfil o un nombre de usuario.");
        return steam.resolveVanity(vanity)
                .map(SteamId::new)
                .orElseThrow(() -> new ApiException(404, "No encuentro ese perfil."));
    }

    /** Además de devolverla, guarda la biblioteca en la base de datos para los recomendadores. */
    @GetMapping("/games")
    List<Game> games(@RequestParam(defaultValue = "") String steamid) {
        checkSteamId(steamid);
        return libraries.download(steamid)
                .orElseThrow(() -> new ApiException(403, "Biblioteca vacía o privada. " + SteamSource.PRIVATE));
    }

    @GetMapping("/achievements")
    Achievements achievements(@RequestParam(defaultValue = "") String steamid, @RequestParam(defaultValue = "") String appid) {
        checkSteamId(steamid);
        return steam.achievements(steamid, checkAppId(appid));
    }

    @GetMapping("/storeinfo")
    StoreInfo storeInfo(@RequestParam(defaultValue = "") String appid) {
        return steam.storeInfo(checkAppId(appid));
    }

    @GetMapping("/tags")
    Tags tags(@RequestParam(defaultValue = "") String appid) {
        return new Tags(steam.tags(checkAppId(appid)));
    }

    static void checkSteamId(String steamid) {
        if (!STEAMID.matcher(steamid).matches()) throw new ApiException(400, "steamid no válido: deben ser 17 dígitos.");
    }

    static String checkAppId(String appid) {
        if (!APPID.matcher(appid).matches()) throw new ApiException(400, "appid no válido: debe ser numérico.");
        return appid;
    }
}

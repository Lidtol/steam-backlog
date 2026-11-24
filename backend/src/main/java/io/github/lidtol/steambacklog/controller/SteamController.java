package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.dto.LibraryStatusDto;
import io.github.lidtol.steambacklog.dto.SteamIdResponse;
import io.github.lidtol.steambacklog.dto.TagsResponse;
import io.github.lidtol.steambacklog.exception.ApiException;
import io.github.lidtol.steambacklog.service.LibraryService;
import io.github.lidtol.steambacklog.service.StatusService;
import io.github.lidtol.steambacklog.steam.SteamSource;
import io.github.lidtol.steambacklog.steam.SteamSource.Achievements;
import io.github.lidtol.steambacklog.steam.SteamSource.Game;
import io.github.lidtol.steambacklog.steam.SteamSource.StoreInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Datos públicos de Steam: se pueden consultar sin iniciar sesión y de cualquier perfil público. Valida lo que
 * llega del navegador y se lo pide a Steam (el real o el falso, según el perfil de Spring).
 */
@RestController
@RequestMapping("/api")
@Tag(name = "Steam", description = "Datos públicos de Steam. No hace falta iniciar sesión.")
public class SteamController {

    private static final Pattern PROFILE_URL = Pattern.compile("steamcommunity\\.com/profiles/(\\d{17})");
    private static final Pattern VANITY_URL = Pattern.compile("steamcommunity\\.com/id/([^/?#]+)");

    private final SteamSource steam;
    private final LibraryService libraries;
    private final StatusService statuses;

    SteamController(SteamSource steam, LibraryService libraries, StatusService statuses) {
        this.steam = steam;
        this.libraries = libraries;
        this.statuses = statuses;
    }

    @GetMapping("/resolve")
    @Operation(summary = "Busca un perfil", description = "Acepta SteamID64, URL de perfil o nombre personalizado (vanity).")
    public SteamIdResponse resolve(@Parameter(example = "meowtester") @RequestParam(defaultValue = "") String q) {
        q = q.trim();
        Matcher profile = PROFILE_URL.matcher(q);
        if (profile.find()) return new SteamIdResponse(profile.group(1));
        if (Checks.STEAMID.matcher(q).matches()) return new SteamIdResponse(q);
        Matcher vanityUrl = VANITY_URL.matcher(q);
        String vanity = vanityUrl.find() ? vanityUrl.group(1) : q;
        if (vanity.isEmpty()) throw new ApiException(400, "Escribe un SteamID64, una URL de perfil o un nombre de usuario.");
        return steam.resolveVanity(vanity)
                .map(SteamIdResponse::new)
                .orElseThrow(() -> new ApiException(404, "No encuentro ese perfil."));
    }

    @GetMapping("/games")
    @Operation(summary = "Biblioteca de un perfil",
            description = "Minutos jugados y última partida de cada juego. Además de devolverla, la guarda en la base "
                    + "de datos para los recomendadores, las duraciones y las estadísticas.")
    public List<Game> games(@Parameter(example = "76561198000000001") @RequestParam(defaultValue = "") String steamid,
                            @Parameter(hidden = true) @AuthenticationPrincipal String me) {
        Checks.steamId(steamid);
        return libraries.download(steamid, steamid.equals(me))
                .orElseThrow(() -> new ApiException(403, "Biblioteca vacía o privada. " + SteamSource.PRIVATE));
    }

    @GetMapping("/games/status")
    @Operation(summary = "Estado y logros de cada juego de una biblioteca",
            description = "El estado que deduce el servidor por horas y logros, sin el elegido a mano (es privado), y "
                    + "los logros ya consultados. Los logros se piden a Steam en segundo plano al cargar la biblioteca: "
                    + "pending dice cuántos faltan.")
    public LibraryStatusDto status(@Parameter(example = "76561198000000001") @RequestParam(defaultValue = "") String steamid) {
        Checks.steamId(steamid);
        return statuses.library(steamid);
    }

    @GetMapping("/achievements")
    @Operation(summary = "Logros de un perfil en un juego")
    public Achievements achievements(@RequestParam(defaultValue = "") String steamid,
                                     @RequestParam(defaultValue = "") String appid) {
        Checks.steamId(steamid);
        return steam.achievements(steamid, Checks.appId(appid));
    }

    @GetMapping("/storeinfo")
    @Operation(summary = "¿Es un juego sin final?", description = "Lo deduce de las categorías de la tienda (MMO, solo multijugador...).")
    public StoreInfo storeInfo(@Parameter(example = "730") @RequestParam(defaultValue = "") String appid) {
        return steam.storeInfo(Checks.appId(appid));
    }

    @GetMapping("/tags")
    @Operation(summary = "Etiquetas de la tienda", description = "De más a menos votada, como mucho 10.")
    public TagsResponse tags(@Parameter(example = "1145360") @RequestParam(defaultValue = "") String appid) {
        return new TagsResponse(steam.tags(Checks.appId(appid)));
    }
}

package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.exception.ApiException;
import java.util.regex.Pattern;

/** Validación de los parámetros que llegan del navegador. */
final class Checks {

    static final Pattern STEAMID = Pattern.compile("^\\d{17}$");
    private static final Pattern APPID = Pattern.compile("^\\d{1,10}$");

    private Checks() {}

    static String steamId(String steamid) {
        if (!STEAMID.matcher(steamid).matches()) throw new ApiException(400, "steamid no válido: deben ser 17 dígitos.");
        return steamid;
    }

    static String appId(String appid) {
        if (!APPID.matcher(appid).matches()) throw new ApiException(400, "appid no válido: debe ser numérico.");
        return appid;
    }
}

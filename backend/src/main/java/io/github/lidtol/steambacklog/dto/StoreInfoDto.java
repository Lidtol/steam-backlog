package io.github.lidtol.steambacklog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.lidtol.steambacklog.steam.SteamSource;

/**
 * Lo que dice la tienda de si un juego tiene final. {@code known}: si se ha podido consultar; {@code endless} y
 * {@code reason} faltan si no.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record StoreInfoDto(boolean known, Boolean endless, String reason) {

    public static StoreInfoDto from(SteamSource.StoreInfo s) {
        return s == null ? null : new StoreInfoDto(s.known(), s.endless(), s.reason());
    }
}

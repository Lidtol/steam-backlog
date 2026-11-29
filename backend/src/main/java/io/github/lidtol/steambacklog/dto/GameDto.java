package io.github.lidtol.steambacklog.dto;

import io.github.lidtol.steambacklog.steam.SteamSource;

/** Un juego de la biblioteca: minutos jugados y última partida (segundos desde 1970; 0 si nunca o no se sabe). */
public record GameDto(long appid, String name, long minutes, long lastPlayed) {

    public static GameDto from(SteamSource.Game g) {
        return new GameDto(g.appid(), g.name(), g.minutes(), g.lastPlayed());
    }
}

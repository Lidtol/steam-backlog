package io.github.lidtol.steambacklog.dto;

import io.github.lidtol.steambacklog.steam.SteamSource;

/** Logros de un perfil en un juego: cuántos tiene el juego y cuántos ha conseguido. */
public record AchievementsDto(int total, int achieved) {

    public static AchievementsDto from(SteamSource.Achievements a) {
        return new AchievementsDto(a.total(), a.achieved());
    }
}

package io.github.lidtol.steambacklog.dto;

import java.util.List;
import java.util.Map;

/**
 * Lo que el usuario ha decidido sobre su biblioteca. {@code status}: appid → estado elegido a mano.
 * {@code duels}: "appidMenor|appidMayor" → appid ganador. {@code dismissed}: juegos en los que ha descartado la
 * sugerencia de "sin final".
 */
public record StateDto(Map<Long, String> status, Map<String, Long> duels, List<Long> dismissed) {

    public StateDto(Map<Long, String> status, Map<String, Long> duels) {
        this(status, duels, List.of());
    }
}

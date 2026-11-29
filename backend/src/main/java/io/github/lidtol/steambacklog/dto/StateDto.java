package io.github.lidtol.steambacklog.dto;

import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * Lo que el usuario ha decidido sobre su biblioteca. {@code status}: appid → estado elegido a mano.
 * {@code duels}: "appidMenor|appidMayor" → appid ganador. {@code dismissed}: juegos en los que ha descartado la
 * sugerencia de "sin final".
 *
 * <p>Los límites son para lo que sube el navegador (POST /api/state): sin ellos, una sola petición podría mandar
 * millones de filas. 20 000 sobra para las bibliotecas más grandes.
 */
public record StateDto(
        @Size(max = StateDto.MAX, message = "Demasiados estados: como mucho 20000.") Map<Long, String> status,
        @Size(max = StateDto.MAX, message = "Demasiados duelos: como mucho 20000.") Map<String, Long> duels,
        @Size(max = StateDto.MAX, message = "Demasiados juegos descartados: como mucho 20000.") List<Long> dismissed) {

    public static final int MAX = 20_000;

    public StateDto(Map<Long, String> status, Map<String, Long> duels) {
        this(status, duels, List.of());
    }
}

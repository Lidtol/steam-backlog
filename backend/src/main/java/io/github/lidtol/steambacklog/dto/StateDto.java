package io.github.lidtol.steambacklog.dto;

import java.util.Map;

/**
 * Lo que el usuario ha decidido sobre su biblioteca. {@code status}: appid → estado elegido a mano.
 * {@code duels}: "appidMenor|appidMayor" → appid ganador.
 */
public record StateDto(Map<Long, String> status, Map<String, Long> duels) {}

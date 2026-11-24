package io.github.lidtol.steambacklog.dto;

import java.util.Map;

/**
 * Estado deducido de cada juego de una biblioteca (appid → estado y logros) y cuántos logros quedan por consultar:
 * mientras sea mayor que 0, el frontend vuelve a preguntar.
 */
public record LibraryStatusDto(Map<Long, GameStateDto> games, long pending) {}

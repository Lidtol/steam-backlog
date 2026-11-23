package io.github.lidtol.steambacklog.dto;

/**
 * Duración estimada de un juego en horas. {@code source}: "pasados" si es la mediana de quienes lo han marcado
 * como pasado, o "jugadores" si es una aproximación con las horas de quienes lo han jugado. {@code samples}: cuántos
 * perfiles se han usado.
 */
public record DurationDto(double hours, int samples, String source) {}

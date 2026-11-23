package io.github.lidtol.steambacklog.dto;

import java.util.Map;

/** Juegos en cada estado ("pasado" → 12...), tal como los cuenta el frontend con logros incluidos. */
public record CountsBody(Map<String, Integer> counts) {}

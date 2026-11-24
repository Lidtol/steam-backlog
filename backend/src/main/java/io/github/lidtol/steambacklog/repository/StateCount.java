package io.github.lidtol.steambacklog.repository;

/** Cuántos juegos de una biblioteca hay en un estado de enriquecimiento (null: sin encolar). */
public record StateCount(String state, long games) {}

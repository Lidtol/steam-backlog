package io.github.lidtol.steambacklog.dto;

/**
 * Cómo va el enriquecimiento de tu biblioteca: juegos que aún esperan datos de la tienda, los que ya los tienen y los
 * que han fallado varias veces seguidas, y cuántos juegos esperan a que se consulten tus logros.
 */
public record EnrichmentDto(long pending, long done, long failed, long achievements) {}

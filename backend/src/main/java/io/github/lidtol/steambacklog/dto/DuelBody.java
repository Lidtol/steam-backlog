package io.github.lidtol.steambacklog.dto;

/** Respuesta a un duelo entre los juegos {@code a} y {@code b}. */
public record DuelBody(long a, long b, long winner) {}

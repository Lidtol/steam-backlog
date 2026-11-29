package io.github.lidtol.steambacklog.dto;

import jakarta.validation.constraints.Positive;

/** Respuesta a un duelo entre los juegos {@code a} y {@code b}. */
public record DuelBody(
        @Positive(message = "Los appid del duelo tienen que ser positivos.") long a,
        @Positive(message = "Los appid del duelo tienen que ser positivos.") long b,
        @Positive(message = "Los appid del duelo tienen que ser positivos.") long winner) {}

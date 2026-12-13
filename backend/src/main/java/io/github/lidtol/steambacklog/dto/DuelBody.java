package io.github.lidtol.steambacklog.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * Respuesta a un duelo entre los juegos {@code a} y {@code b}.
 *
 * <p>Son {@code Long} y no {@code long} para que un campo que falta llegue como null y lo rechace {@code @NotNull}
 * con un mensaje que dice cuál es. Con un primitivo, Jackson fallaba antes de validar y el usuario solo veía «no es
 * un JSON válido», aunque el JSON estuviera bien escrito.
 */
public record DuelBody(
        @NotNull(message = "Falta el campo «a».")
        @Positive(message = "Los appid del duelo tienen que ser positivos.") Long a,
        @NotNull(message = "Falta el campo «b».")
        @Positive(message = "Los appid del duelo tienen que ser positivos.") Long b,
        @NotNull(message = "Falta el campo «winner».")
        @Positive(message = "Los appid del duelo tienen que ser positivos.") Long winner) {}

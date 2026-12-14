package io.github.lidtol.steambacklog.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** Tu opinión sobre un juego: "like", "dislike" o "" para quitarla. */
public record FeedbackBody(
        @NotNull(message = "Falta el campo «opinion». Para quitarla, manda \"opinion\": \"\".")
        @Pattern(regexp = "like|dislike|", message = "opinion tiene que ser like, dislike o vacía.") String opinion) {}

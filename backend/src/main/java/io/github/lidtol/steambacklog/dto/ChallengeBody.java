package io.github.lidtol.steambacklog.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** Un reto para este mes: tipo (pasar, horas o reducir) y a cuánto llegar. */
public record ChallengeBody(
        @NotNull(message = "Falta el campo «kind».")
        @Pattern(regexp = "pasar|horas|reducir", message = "kind tiene que ser pasar, horas o reducir.") String kind,
        @NotNull(message = "Falta el campo «target».")
        @Min(value = 1, message = "target tiene que estar entre 1 y 1000.")
        @Max(value = 1000, message = "target tiene que estar entre 1 y 1000.") Integer target) {}

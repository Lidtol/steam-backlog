package io.github.lidtol.steambacklog.dto;

import io.github.lidtol.steambacklog.validation.ValidStatus;
import jakarta.validation.constraints.NotNull;

/**
 * Estado de un juego ("pasado", "jugando"...). Vacío ({@code ""}) para volver al estado deducido.
 *
 * <p>{@code @NotNull} separa «no viene» de «viene vacío». Sin él, un cuerpo con la clave mal escrita
 * ({@code {"estado": "pasado"}}) llegaba con {@code status} a null, porque Jackson ignora las claves que no conoce, y
 * se trataba como vacío: se borraba el estado elegido y la respuesta era 200. Ahora es un 400 que dice qué falta.
 */
public record StatusBody(
        @NotNull(message = "Falta el campo «status». Para volver al estado deducido, manda \"status\": \"\".")
        @ValidStatus String status) {}

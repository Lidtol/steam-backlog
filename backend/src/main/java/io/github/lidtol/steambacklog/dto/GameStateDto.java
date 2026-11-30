package io.github.lidtol.steambacklog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.lidtol.steambacklog.model.Status;

/**
 * Estado de un juego deducido por el servidor (sin contar el elegido a mano, que el frontend ya conoce) y los logros,
 * si se han consultado. El estado sale en el JSON con su texto de siempre ("pasado"...): ver {@link Status}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record GameStateDto(Status status, Integer unlocked, Integer total) {}

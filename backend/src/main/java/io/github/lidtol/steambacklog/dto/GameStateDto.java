package io.github.lidtol.steambacklog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Estado de un juego deducido por el servidor (sin contar el elegido a mano, que el frontend ya conoce) y los logros,
 * si se han consultado.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record GameStateDto(String status, Integer unlocked, Integer total) {}

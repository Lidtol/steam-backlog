package io.github.lidtol.steambacklog.dto;

/** Estado de un juego ("pasado", "jugando"...). Vacío para volver al estado deducido. */
public record StatusBody(String status) {}

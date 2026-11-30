package io.github.lidtol.steambacklog.dto;

import io.github.lidtol.steambacklog.validation.ValidStatus;

/** Estado de un juego ("pasado", "jugando"...). Vacío para volver al estado deducido. */
public record StatusBody(@ValidStatus String status) {}

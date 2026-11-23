package io.github.lidtol.steambacklog.repository;

/** Minutos que un perfil le ha echado a un juego (fila de las consultas de duración). */
public record AppMinutes(long appid, long minutes) {}

package io.github.lidtol.steambacklog.repository;

/** Cuántos perfiles tienen un juego (fila de la consulta de popularidad del colaborativo). */
public record AppCount(long appid, long profiles) {}

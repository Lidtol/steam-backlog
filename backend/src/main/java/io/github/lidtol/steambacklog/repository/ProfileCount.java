package io.github.lidtol.steambacklog.repository;

/** Un número por perfil: sus juegos, o los que tiene en común con otro (filas de la lista de amigos). */
public record ProfileCount(String steamid, long count) {}

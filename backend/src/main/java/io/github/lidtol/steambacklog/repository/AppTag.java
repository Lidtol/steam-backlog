package io.github.lidtol.steambacklog.repository;

/** Una etiqueta de un juego (resultado de {@link GameRepository#tagNamesOf}). */
public record AppTag(long appid, String tag) {}

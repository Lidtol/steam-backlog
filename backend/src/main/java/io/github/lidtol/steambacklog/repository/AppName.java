package io.github.lidtol.steambacklog.repository;

/** Un juego del catálogo con su nombre, sin cargar la entidad entera. */
public record AppName(long appid, String name) {}

package io.github.lidtol.steambacklog.dto;

/**
 * Un amigo de Steam en tu lista. {@code games} es null si su biblioteca aún no se ha descargado (pasa con más de 60
 * amigos: se descargan en las siguientes consultas) y 0 si es privada o está vacía. {@code common}: juegos que
 * tenéis los dos.
 */
public record FriendDto(String steamid, String name, String avatar, Long games, long common) {}

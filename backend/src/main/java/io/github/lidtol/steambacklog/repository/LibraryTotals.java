package io.github.lidtol.steambacklog.repository;

/** Resumen de una biblioteca calculado en la base de datos (count / sum). */
public record LibraryTotals(Long games, Long played, Long minutes) {

    public LibraryTotals {
        games = games == null ? 0 : games;
        played = played == null ? 0 : played;
        minutes = minutes == null ? 0 : minutes;
    }
}

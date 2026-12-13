package io.github.lidtol.steambacklog.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Estadísticas de la biblioteca del usuario. */
public record StatsResponse(Totals totals, List<Day> history, List<TagHours> hoursByTag, List<YearCount> lastPlayedByYear,
                            List<TasteTag> taste) {

    public record Totals(long games, long played, double hours) {}

    /** Foto de un día: juegos en cada estado y horas jugadas en total. */
    public record Day(LocalDate date, Map<String, Integer> counts, double hours) {}

    /** Horas jugadas en juegos con esta etiqueta (un juego cuenta en todas sus etiquetas). */
    public record TagHours(String tag, double hours, int games) {}

    /** Juegos cuya última partida fue en ese año. */
    public record YearCount(int year, int games) {}

    /**
     * Una etiqueta de tu perfil de gustos, el mismo que usa el recomendador. {@code weight}: de 0 a 1, relativo a la
     * que más pesa (que vale 1).
     */
    public record TasteTag(String tag, double weight) {}
}

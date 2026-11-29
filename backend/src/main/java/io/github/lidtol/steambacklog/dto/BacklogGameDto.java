package io.github.lidtol.steambacklog.dto;

import io.github.lidtol.steambacklog.recommend.BacklogScorer;
import java.util.List;

/**
 * Juego del backlog puntuado. {@code affinity}: cuánto se parece a lo que más juegas. {@code reasons}: las etiquetas
 * que más pesan a su favor. {@code duration}: horas estimadas para pasarlo, null si no se sabe.
 */
public record BacklogGameDto(long appid, double score, double affinity, List<String> reasons, Double duration) {

    public static BacklogGameDto from(BacklogScorer.Scored s) {
        return new BacklogGameDto(s.appid(), s.score(), s.affinity(), s.reasons(), s.duration());
    }
}

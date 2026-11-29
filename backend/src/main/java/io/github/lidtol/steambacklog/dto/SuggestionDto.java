package io.github.lidtol.steambacklog.dto;

import io.github.lidtol.steambacklog.recommend.HybridScorer;
import java.util.List;

/**
 * Juego que no tienes. {@code source}: "vecinos" (lo juegan perfiles parecidos) o "contenido" (sus etiquetas encajan
 * con lo que juegas). {@code players} y {@code hours}: perfiles parecidos que lo han jugado y su media de horas.
 * {@code because}: juegos tuyos a los que se parece. {@code tags}: tus etiquetas que más encajan.
 */
public record SuggestionDto(long appid, String name, double score, String source, int players, double hours,
                            List<String> because, List<String> tags) {

    public static SuggestionDto from(HybridScorer.Suggestion s) {
        return new SuggestionDto(s.appid(), s.name(), s.score(), s.source(), s.players(), s.hours(),
                s.because(), s.tags());
    }
}

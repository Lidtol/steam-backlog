package io.github.lidtol.steambacklog.dto;

import io.github.lidtol.steambacklog.recommend.HybridScorer;
import java.util.List;

/**
 * Recomendaciones de juegos que no tienes. {@code neighbors}: perfiles parecidos encontrados. {@code weight}: cuánto
 * ha pesado lo que juegan ellos (0 a 1); el resto, el contenido.
 */
public record SimilarDto(int neighbors, double weight, List<SuggestionDto> games) {

    public static SimilarDto from(HybridScorer.Result r) {
        return new SimilarDto(r.neighbors(), r.weight(), r.games().stream().map(SuggestionDto::from).toList());
    }
}

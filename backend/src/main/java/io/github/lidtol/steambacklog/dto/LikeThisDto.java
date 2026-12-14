package io.github.lidtol.steambacklog.dto;

import io.github.lidtol.steambacklog.recommend.LikeThis;
import java.util.List;

/**
 * Juego de tu backlog parecido a otro. {@code similarity}: de 0 a 1 (coseno de las etiquetas). {@code shared}: las
 * etiquetas en común que más pesan en ese parecido.
 */
public record LikeThisDto(long appid, double similarity, List<String> shared) {

    public static LikeThisDto from(LikeThis.Match m) {
        return new LikeThisDto(m.appid(), m.similarity(), m.shared());
    }
}

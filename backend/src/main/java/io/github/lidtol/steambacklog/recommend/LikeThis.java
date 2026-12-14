package io.github.lidtol.steambacklog.recommend;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * «Parecidos a este»: los juegos de tu backlog cuyas etiquetas se parecen más a las de uno concreto. Usa los mismos
 * vectores TF-IDF que el resto del recomendador ({@link TfIdf}), calculados sobre tu biblioteca: así una etiqueta que
 * tienen casi todos tus juegos no cuenta como parecido.
 */
public final class LikeThis {

    /** Un juego parecido: coseno entre los dos vectores (0 a 1) y las etiquetas que más aportan a ese parecido. */
    public record Match(long appid, double similarity, List<String> shared) {}

    /** Cuántas etiquetas en común se enseñan de cada juego. */
    static final int SHARED = 3;

    private LikeThis() {}

    /**
     * @param appid el juego del que se parte
     * @param tags etiquetas de toda la biblioteca (las de los juegos sin etiquetas pueden faltar o venir vacías)
     * @param candidates entre qué juegos se busca; el propio {@code appid} nunca sale
     * @return de más a menos parecido, solo los que comparten algo; vacío si el juego no tiene etiquetas
     */
    public static List<Match> to(long appid, Map<Long, List<String>> tags, Set<Long> candidates, int limit) {
        Map<Long, Map<String, Double>> vectors = TfIdf.vectors(tags);
        Map<String, Double> v = vectors.get(appid);
        if (v == null) return List.of();
        return candidates.stream()
                .filter(id -> id != appid && vectors.containsKey(id))
                .map(id -> match(id, v, vectors.get(id)))
                .filter(m -> m.similarity() > 0)
                .sorted(Comparator.comparingDouble(Match::similarity).reversed().thenComparingLong(Match::appid))
                .limit(limit)
                .toList();
    }

    private static Match match(long appid, Map<String, Double> a, Map<String, Double> b) {
        List<String> shared = a.entrySet().stream()
                .filter(e -> b.containsKey(e.getKey()))
                .map(e -> Map.entry(e.getKey(), e.getValue() * b.get(e.getKey())))
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(SHARED)
                .map(Map.Entry::getKey)
                .toList();
        return new Match(appid, Sparse.cosine(a, b), shared);
    }
}

package io.github.lidtol.steambacklog.recommend;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Vectores TF-IDF de etiquetas, los que usan el backlog (afinidad y duelos) y el colaborativo (el «Porque se parece
 * a...»). Están aquí para que los dos midan igual el parecido entre juegos.
 */
public final class TfIdf {

    private TfIdf() {}

    /**
     * TF: las etiquetas vienen de más a menos votada, la i-ésima pesa 1/√(i+1).
     * IDF: ln((N+1)/(df+1)), con N los juegos que se pasan: vale 0 para una etiqueta presente en todos ellos.
     * Los vectores salen normalizados (longitud 1). Los juegos sin etiquetas no tienen vector.
     */
    public static Map<Long, Map<String, Double>> vectors(Map<Long, List<String>> tags) {
        Map<Long, List<String>> docs = new HashMap<>();
        tags.forEach((id, t) -> {
            if (t != null && !t.isEmpty()) docs.put(id, t);
        });
        Map<String, Integer> df = new HashMap<>();
        for (List<String> t : docs.values()) Set.copyOf(t).forEach(tag -> df.merge(tag, 1, Integer::sum));
        Map<Long, Map<String, Double>> out = new HashMap<>();
        docs.forEach((id, t) -> {
            Map<String, Double> v = new HashMap<>();
            for (int i = 0; i < t.size(); i++) {
                String tag = t.get(i);
                double idf = Math.log((docs.size() + 1.0) / (df.get(tag) + 1.0));
                if (idf > 0) v.putIfAbsent(tag, idf / Math.sqrt(i + 1));
            }
            out.put(id, Sparse.normalized(v));
        });
        return out;
    }
}

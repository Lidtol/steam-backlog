package io.github.lidtol.steambacklog.recommend;

import java.util.HashMap;
import java.util.Map;

/** Operaciones con vectores dispersos (clave → valor), que es como se representan etiquetas y bibliotecas. */
public final class Sparse {

    private Sparse() {}

    public static <K> double dot(Map<K, Double> a, Map<K, Double> b) {
        if (a.size() > b.size()) return dot(b, a);
        double sum = 0;
        for (var e : a.entrySet()) sum += e.getValue() * b.getOrDefault(e.getKey(), 0.0);
        return sum;
    }

    public static <K> double norm(Map<K, Double> a) {
        return Math.sqrt(dot(a, a));
    }

    /** Similitud coseno: 1 si apuntan igual, 0 si no comparten nada. 0 también si alguno es nulo. */
    public static <K> double cosine(Map<K, Double> a, Map<K, Double> b) {
        double n = norm(a) * norm(b);
        return n == 0 ? 0 : dot(a, b) / n;
    }

    /** a + k·b, en un vector nuevo. */
    public static <K> Map<K, Double> plus(Map<K, Double> a, double k, Map<K, Double> b) {
        Map<K, Double> out = new HashMap<>(a);
        b.forEach((key, v) -> out.merge(key, k * v, Double::sum));
        return out;
    }

    public static <K> Map<K, Double> normalized(Map<K, Double> a) {
        double n = norm(a);
        if (n == 0) return a;
        Map<K, Double> out = new HashMap<>();
        a.forEach((k, v) -> out.put(k, v / n));
        return out;
    }
}

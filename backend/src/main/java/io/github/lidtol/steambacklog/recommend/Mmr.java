package io.github.lidtol.steambacklog.recommend;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleBiFunction;
import java.util.function.ToDoubleFunction;

/**
 * Maximal Marginal Relevance: reordena una lista para que no salgan seguidos elementos casi iguales.
 * En cada paso elige el que maximiza {@code λ·puntuación − (1−λ)·parecido con lo ya elegido}.
 */
public final class Mmr {

    private Mmr() {}

    public static <T> List<T> rerank(List<T> items, ToDoubleFunction<T> score, ToDoubleBiFunction<T, T> similarity, double lambda) {
        List<T> left = new ArrayList<>(items);
        List<T> out = new ArrayList<>();
        // parecido máximo de cada pendiente con lo ya elegido, actualizado en cada paso (O(n²) en total)
        double[] maxSim = new double[left.size()];
        while (!left.isEmpty()) {
            int best = 0;
            double bestValue = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < left.size(); i++) {
                double value = lambda * score.applyAsDouble(left.get(i)) - (1 - lambda) * maxSim[i];
                if (value > bestValue) {
                    bestValue = value;
                    best = i;
                }
            }
            T chosen = left.remove(best);
            out.add(chosen);
            double[] next = new double[left.size()];
            for (int i = 0, j = 0; i < maxSim.length; i++) {
                if (i == best) continue;
                next[j] = Math.max(maxSim[i], similarity.applyAsDouble(left.get(j), chosen));
                j++;
            }
            maxSim = next;
        }
        return out;
    }
}

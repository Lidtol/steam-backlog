package io.github.lidtol.steambacklog.recommend;

import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Evaluación offline «hold-out» de un recomendador de juegos que no tienes: ¿recomienda lo que de verdad acabarías
 * jugando?
 * <ol>
 *   <li>A cada perfil con al menos {@value #MIN_PLAYED} juegos jugados se le ocultan sus juegos más jugados (el 20 %,
 *       entre 1 y 5). Son lo que sabemos seguro que le gusta.</li>
 *   <li>Ocultar es <b>quitarlos de su biblioteca</b>: si solo se quitaran de los resultados, el recomendador los
 *       descartaría por «ya lo tienes» y la métrica saldría siempre 0.</li>
 *   <li>Se le piden {@value #K} recomendaciones mirando todos los demás perfiles tal cual.</li>
 *   <li>Hit@K: 1 si sale al menos uno de los ocultos. Recall@K: qué parte de los ocultos sale. Las dos se promedian
 *       entre todos los perfiles evaluados.</li>
 * </ol>
 * No sabe nada de cómo funciona cada recomendador: recibe un {@link Recommender}, así que se puede volver a usar
 * tal cual cuando cambien los algoritmos.
 */
final class RecommenderEvaluator {

    static final int K = 10;
    static final int MIN_PLAYED = 5;
    static final double HOLDOUT = 0.2;
    static final int MIN_HIDDEN = 1;
    static final int MAX_HIDDEN = 5;

    /** Cualquier recomendador: con mi biblioteca y la de los demás, los appid que me recomienda, el mejor primero. */
    @FunctionalInterface
    interface Recommender {
        List<Long> recommend(List<Played> mine, Map<String, List<Played>> others, int k);
    }

    record Metrics(String name, int users, double hitAtK, double recallAtK) {}

    /**
     * Baseline «más populares»: los juegos que más perfiles tienen (jugados o no), sin los que ya tengo. A igualdad,
     * el appid más bajo, para que salga siempre lo mismo. Si un recomendador no gana a esto, no aporta nada.
     */
    static final Recommender MOST_POPULAR = (mine, others, k) -> {
        Set<Long> owned = new HashSet<>();
        mine.forEach(p -> owned.add(p.appid()));
        Map<Long, Integer> count = new HashMap<>();
        others.values().forEach(games -> games.stream()
                .map(Played::appid)
                .distinct()
                .filter(id -> !owned.contains(id))
                .forEach(id -> count.merge(id, 1, Integer::sum)));
        return count.entrySet().stream()
                .sorted(Map.Entry.<Long, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(k)
                .map(Map.Entry::getKey)
                .toList();
    };

    private RecommenderEvaluator() {}

    /** Cuántos juegos se ocultan a un perfil que ha jugado {@code played}: el 20 %, entre 1 y 5. */
    static int hiddenCount(int played) {
        return Math.clamp(Math.round(played * HOLDOUT), MIN_HIDDEN, MAX_HIDDEN);
    }

    /** Los juegos que se ocultan: los más jugados (a igualdad de horas, el appid más bajo). Vacío si juega poco. */
    static Set<Long> hidden(List<Played> library) {
        List<Played> played = library.stream()
                .filter(p -> p.minutes() > 0)
                .sorted(Comparator.comparingLong(Played::minutes).reversed().thenComparingLong(Played::appid))
                .toList();
        if (played.size() < MIN_PLAYED) return Set.of();
        Set<Long> out = new HashSet<>();
        played.subList(0, hiddenCount(played.size())).forEach(p -> out.add(p.appid()));
        return out;
    }

    static Metrics evaluate(String name, Recommender recommender, Map<String, List<Played>> profiles) {
        return evaluate(name, recommender, profiles, id -> true);
    }

    /**
     * @param evaluated qué perfiles se evalúan; los demás solo sirven de vecinos (por ejemplo, evaluar los perfiles
     *                  escritos a mano usando los generados solo como vecinos)
     */
    static Metrics evaluate(String name, Recommender recommender, Map<String, List<Played>> profiles,
                            Predicate<String> evaluated) {
        int users = 0;
        double hits = 0, recall = 0;
        for (var entry : profiles.entrySet()) {
            if (!evaluated.test(entry.getKey())) continue;
            Set<Long> hidden = hidden(entry.getValue());
            if (hidden.isEmpty()) continue;
            List<Played> mine = entry.getValue().stream().filter(p -> !hidden.contains(p.appid())).toList();
            Map<String, List<Played>> others = new LinkedHashMap<>(profiles);
            others.remove(entry.getKey());

            List<Long> top = recommender.recommend(mine, others, K);
            long found = top.stream().limit(K).distinct().filter(hidden::contains).count();
            users++;
            hits += found > 0 ? 1 : 0;
            recall += (double) found / hidden.size();
        }
        return users == 0 ? new Metrics(name, 0, 0, 0) : new Metrics(name, users, hits / users, recall / users);
    }

    /** Tabla en Markdown, lista para pegar en el README. */
    static String table(String dataset, List<Metrics> rows) {
        StringBuilder out = new StringBuilder("\n" + dataset + "\n\n")
                .append("| Recomendador | Usuarios | Hit@").append(K).append(" | Recall@").append(K).append(" |\n")
                .append("|---|---:|---:|---:|\n");
        for (Metrics m : rows) {
            out.append(String.format(Locale.ROOT, "| %s | %d | %.3f | %.3f |%n", m.name(), m.users(), m.hitAtK(), m.recallAtK()));
        }
        return out.toString();
    }
}

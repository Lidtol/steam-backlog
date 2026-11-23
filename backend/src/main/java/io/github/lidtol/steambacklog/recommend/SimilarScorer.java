package io.github.lidtol.steambacklog.recommend;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * ¿Qué juegos que no tengo me recomiendas? Filtrado colaborativo basado en usuarios.
 * <ol>
 *   <li>Cada perfil es un vector appid → log(1 + horas) con los juegos que ha jugado. El logaritmo hace que 100 h
 *       pesen más que 10 h, pero sin que un juego de 2000 h aplaste a todo lo demás.</li>
 *   <li>Parecido entre perfiles = coseno × n/(n + 3), con n los juegos jugados en común: así dos perfiles que
 *       solo comparten un juego no salen "idénticos".</li>
 *   <li>Se quedan los {@value #NEIGHBORS} perfiles más parecidos.</li>
 *   <li>Puntuación de un juego que no tienes = Σ parecido × log(1 + horas que le echó ese perfil) / Σ parecido.
 *       Sube si lo juegan muchos vecinos, si se parecen mucho a ti y si le han echado muchas horas.</li>
 *   <li>MMR con las etiquetas (si se conocen) para que la lista sea variada.</li>
 * </ol>
 */
public final class SimilarScorer {

    public record Played(long appid, String name, long minutes) {}

    /** {@code players}: cuántos perfiles parecidos lo han jugado; {@code hours}: media de horas entre ellos. */
    public record Suggestion(long appid, String name, double score, int players, double hours) {}

    public record Result(int neighbors, List<Suggestion> games) {}

    public static final int NEIGHBORS = 20;
    static final double SHRINK = 3;
    static final double MMR_LAMBDA = 0.8;

    private SimilarScorer() {}

    /**
     * @param disliked juegos que el usuario abandonó: no cuentan para buscar perfiles parecidos
     * @param tags vector de etiquetas de un appid (vacío si no se conoce), solo para variar la lista
     */
    public static Result recommend(List<Played> mine, Set<Long> disliked, Map<String, List<Played>> others,
                            Function<Long, Map<String, Double>> tags, int limit) {
        Set<Long> owned = new HashSet<>();
        mine.forEach(p -> owned.add(p.appid()));
        Map<Long, Double> me = vector(mine.stream().filter(p -> !disliked.contains(p.appid())).toList());

        record Neighbor(double similarity, List<Played> games) {}
        List<Neighbor> neighbors = new ArrayList<>();
        others.forEach((id, games) -> {
            double sim = similarity(me, vector(games));
            if (sim > 0) neighbors.add(new Neighbor(sim, games));
        });
        neighbors.sort(Comparator.comparingDouble(Neighbor::similarity).reversed());
        List<Neighbor> top = neighbors.subList(0, Math.min(NEIGHBORS, neighbors.size()));
        double totalSim = top.stream().mapToDouble(Neighbor::similarity).sum();

        Map<Long, Double> score = new HashMap<>();
        Map<Long, Integer> players = new HashMap<>();
        Map<Long, Long> minutes = new HashMap<>();
        Map<Long, String> names = new HashMap<>();
        for (Neighbor n : top) {
            for (Played p : n.games()) {
                if (p.minutes() <= 0 || owned.contains(p.appid())) continue;
                score.merge(p.appid(), n.similarity() * rating(p.minutes()) / totalSim, Double::sum);
                players.merge(p.appid(), 1, Integer::sum);
                minutes.merge(p.appid(), p.minutes(), Long::sum);
                names.putIfAbsent(p.appid(), p.name());
            }
        }
        List<Suggestion> ranked = score.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(limit * 3L) // MMR solo entre los mejores
                .map(e -> {
                    long id = e.getKey();
                    int count = players.get(id);
                    return new Suggestion(id, names.get(id), e.getValue(), count, minutes.get(id) / 60.0 / count);
                })
                .toList();
        List<Suggestion> varied = Mmr.rerank(ranked, Suggestion::score,
                (a, b) -> Sparse.cosine(tags.apply(a.appid()), tags.apply(b.appid())), MMR_LAMBDA);
        return new Result(top.size(), varied.subList(0, Math.min(limit, varied.size())));
    }

    static double rating(long minutes) {
        return Math.log1p(minutes / 60.0);
    }

    static Map<Long, Double> vector(List<Played> games) {
        Map<Long, Double> v = new HashMap<>();
        for (Played p : games) if (p.minutes() > 0) v.put(p.appid(), rating(p.minutes()));
        return v;
    }

    static double similarity(Map<Long, Double> a, Map<Long, Double> b) {
        long common = a.keySet().stream().filter(b::containsKey).count();
        return Sparse.cosine(a, b) * common / (common + SHRINK);
    }
}

package io.github.lidtol.steambacklog.recommend;

import io.github.lidtol.steambacklog.model.Status;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * ¿Qué juegos que no tengo me recomiendas? Filtrado colaborativo basado en usuarios.
 * <ol>
 *   <li>Cada perfil es un vector appid → log(1 + horas) × IDF con los juegos que ha jugado. El logaritmo hace que
 *       100 h pesen más que 10 h, pero sin que un juego de 2000 h aplaste a todo lo demás. El IDF del juego,
 *       ln(perfiles / perfiles que lo tienen), quita peso a lo que tiene todo el mundo: compartir Counter-Strike no
 *       dice nada de dos personas; compartir Hollow Knight, sí.</li>
 *   <li>Si el vecino usa la app y ha marcado el juego: abandonado cuenta como no jugado y pasado vale
 *       {@value #FINISHED_BONUS} veces más (lo mismo que en el perfil del backlog).</li>
 *   <li>Parecido entre perfiles = coseno × n/(n + 3), con n los juegos jugados en común: así dos perfiles que
 *       solo comparten un juego no salen "idénticos".</li>
 *   <li>Se quedan los {@value #NEIGHBORS} perfiles más parecidos.</li>
 *   <li>Puntuación de un juego que no tienes = IDF × Σ parecido × log(1 + horas que le echó ese perfil) / Σ parecido.
 *       Sube si lo juegan muchos vecinos, si se parecen mucho a ti y si le han echado muchas horas, y baja si lo
 *       tiene todo el mundo (si no, los superventas saldrían primero en todas las listas).</li>
 *   <li>Fuera lo que la tienda dice que no es un juego (demos, bandas sonoras, herramientas...).</li>
 *   <li>MMR con las etiquetas (si se conocen) para que la lista sea variada.</li>
 *   <li>Para explicarlo, los dos juegos tuyos con más log(1 + horas) × parecido de etiquetas (TF-IDF) con el
 *       recomendado: «Porque se parece a Hades y Dead Cells».</li>
 * </ol>
 */
public final class SimilarScorer {

    /** {@code status}: el que ha elegido a mano en la app (null si no lo ha marcado o no la usa). */
    public record Played(long appid, String name, long minutes, Status status) {

        public Played(long appid, String name, long minutes) {
            this(appid, name, minutes, null);
        }
    }

    /**
     * {@code players}: cuántos perfiles parecidos lo han jugado; {@code hours}: media de horas entre ellos;
     * {@code because}: hasta {@value #BECAUSE} juegos tuyos a los que se parece (vacío si no se conocen etiquetas).
     */
    public record Suggestion(long appid, String name, double score, int players, double hours, List<String> because) {}

    public record Result(int neighbors, List<Suggestion> games) {}

    /** Cuántos perfiles hay ({@code profiles}) y cuántos tienen cada juego ({@code owners}), para el IDF. */
    public record Popularity(int profiles, Function<Long, Integer> owners) {

        /** Contando las bibliotecas que se tienen en memoria: la mía y las de los demás. */
        public static Popularity of(List<Played> mine, Map<String, List<Played>> others) {
            Map<Long, Integer> count = new HashMap<>();
            mine.stream().map(Played::appid).distinct().forEach(id -> count.merge(id, 1, Integer::sum));
            others.values().forEach(games -> games.stream().map(Played::appid).distinct()
                    .forEach(id -> count.merge(id, 1, Integer::sum)));
            return new Popularity(others.size() + 1, id -> count.getOrDefault(id, 0));
        }
    }

    public static final int NEIGHBORS = 20;
    /**
     * Juegos jugados en común que hacen falta para que un perfil se tenga en cuenta (el prefiltro de la base de
     * datos). Se puede cambiar con app.similar.min-common-games.
     */
    public static final int MIN_COMMON_GAMES = 2;
    static final double SHRINK = 3;
    static final double MMR_LAMBDA = 0.8;
    /** Un juego que el vecino ha marcado como pasado le ha gustado lo bastante como para acabarlo. */
    static final double FINISHED_BONUS = 1.5;
    static final int BECAUSE = 2;

    private SimilarScorer() {}

    /** Con el IDF contado sobre las bibliotecas que se pasan y sin saber qué es un juego y qué no (para los tests). */
    public static Result recommend(List<Played> mine, Set<Long> disliked, Map<String, List<Played>> others,
                                   Function<Long, List<String>> tags, int limit) {
        return recommend(mine, disliked, others, Popularity.of(mine, others), appid -> true, tags, limit);
    }

    /**
     * @param disliked juegos que el usuario abandonó: no cuentan para buscar perfiles parecidos
     * @param popularity cuántos perfiles tienen cada juego, contando todos (no solo {@code others}, que puede venir
     *                   ya filtrado)
     * @param isGame false para lo que la tienda dice que no es un juego; lo que aún no se sabe, true
     * @param tags etiquetas de un appid, de más a menos votada (vacía si no se conocen): para variar la lista y para
     *             explicarla
     */
    public static Result recommend(List<Played> mine, Set<Long> disliked, Map<String, List<Played>> others,
                                   Popularity popularity, Predicate<Long> isGame, Function<Long, List<String>> tags,
                                   int limit) {
        Set<Long> owned = new HashSet<>();
        mine.forEach(p -> owned.add(p.appid()));
        Function<Long, Double> idf = appid -> idf(popularity, appid);
        List<Played> liked = mine.stream().filter(p -> !disliked.contains(p.appid()) && p.minutes() > 0).toList();
        Map<Long, Double> me = vector(liked, idf);

        record Neighbor(double similarity, List<Played> games) {}
        List<Neighbor> neighbors = new ArrayList<>();
        others.forEach((id, games) -> {
            double sim = similarity(me, vector(games, idf));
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
                double rating = rating(p);
                if (rating <= 0 || owned.contains(p.appid()) || !isGame.test(p.appid())) continue;
                score.merge(p.appid(), n.similarity() * rating * idf.apply(p.appid()) / totalSim, Double::sum);
                players.merge(p.appid(), 1, Integer::sum);
                minutes.merge(p.appid(), p.minutes(), Long::sum);
                names.putIfAbsent(p.appid(), p.name());
            }
        }
        Map<Long, List<String>> tagCache = new HashMap<>();
        Function<Long, List<String>> tagsOf = appid -> tagCache.computeIfAbsent(appid, tags);
        List<Suggestion> ranked = score.entrySet().stream()
                .filter(e -> e.getValue() > 0) // lo tiene todo el mundo: IDF 0
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(limit * 3L) // MMR solo entre los mejores
                .map(e -> {
                    long id = e.getKey();
                    int count = players.get(id);
                    return new Suggestion(id, names.get(id), e.getValue(), count, minutes.get(id) / 60.0 / count, List.of());
                })
                .toList();
        Map<Long, Map<String, Double>> mmrVectors = new HashMap<>();
        List<Suggestion> varied = Mmr.rerank(ranked, Suggestion::score,
                (a, b) -> Sparse.cosine(mmrVectors.computeIfAbsent(a.appid(), id -> plainVector(tagsOf.apply(id))),
                        mmrVectors.computeIfAbsent(b.appid(), id -> plainVector(tagsOf.apply(id)))),
                MMR_LAMBDA);
        List<Suggestion> chosen = varied.subList(0, Math.min(limit, varied.size()));
        return new Result(top.size(), explain(chosen, liked, tagsOf));
    }

    /**
     * Añade a cada recomendación los {@value #BECAUSE} juegos tuyos que más se le parecen, pesando el parecido de
     * etiquetas (TF-IDF, como el backlog) por log(1 + horas): con las horas a secas, un juego de 2000 h saldría de
     * explicación de todo aunque apenas se pareciera.
     */
    static List<Suggestion> explain(List<Suggestion> chosen, List<Played> liked, Function<Long, List<String>> tags) {
        Map<Long, List<String>> because = because(chosen.stream().map(Suggestion::appid).toList(), liked, tags);
        return chosen.stream()
                .map(s -> new Suggestion(s.appid(), s.name(), s.score(), s.players(), s.hours(), because.get(s.appid())))
                .toList();
    }

    /**
     * Para cada juego de {@code chosen}, los {@value #BECAUSE} juegos de {@code liked} que más se le parecen (lista
     * vacía si no se conocen sus etiquetas). Lo usa también el híbrido, para explicar igual los dos orígenes.
     */
    static Map<Long, List<String>> because(List<Long> chosen, List<Played> liked, Function<Long, List<String>> tags) {
        Map<Long, List<String>> docs = new HashMap<>();
        liked.forEach(p -> docs.put(p.appid(), tags.apply(p.appid())));
        chosen.forEach(id -> docs.put(id, tags.apply(id)));
        Map<Long, Map<String, Double>> vectors = TfIdf.vectors(docs);
        Map<Long, List<String>> out = new HashMap<>();
        for (long id : chosen) {
            Map<String, Double> v = vectors.get(id);
            out.put(id, v == null ? List.of() : liked.stream()
                    .filter(p -> vectors.containsKey(p.appid()))
                    .map(p -> Map.entry(p.name(), rating(p.minutes()) * Sparse.cosine(vectors.get(p.appid()), v)))
                    .filter(e -> e.getValue() > 0)
                    .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                    .limit(BECAUSE)
                    .map(Map.Entry::getKey)
                    .toList());
        }
        return out;
    }

    /** Vector sencillo de etiquetas (sin IDF), solo para que MMR sepa qué juegos se parecen. */
    static Map<String, Double> plainVector(List<String> tags) {
        Map<String, Double> v = new HashMap<>();
        for (int i = 0; i < tags.size(); i++) v.putIfAbsent(tags.get(i), 1 / Math.sqrt(i + 1));
        return v;
    }

    static double rating(long minutes) {
        return Math.log1p(minutes / 60.0);
    }

    /** Lo que dice de sus gustos que un perfil haya jugado un juego, según las horas y el estado que le haya dado. */
    static double rating(Played p) {
        if (p.minutes() <= 0 || p.status() == Status.ABANDONADO) return 0;
        return rating(p.minutes()) * (p.status() == Status.PASADO ? FINISHED_BONUS : 1);
    }

    /** ln(perfiles / perfiles que lo tienen): 0 si lo tiene todo el mundo. */
    static double idf(Popularity popularity, long appid) {
        return Math.log((double) popularity.profiles() / Math.max(1, popularity.owners().apply(appid)));
    }

    static Map<Long, Double> vector(List<Played> games) {
        return vector(games, appid -> 1.0);
    }

    static Map<Long, Double> vector(List<Played> games, Function<Long, Double> idf) {
        Map<Long, Double> v = new HashMap<>();
        for (Played p : games) {
            double w = rating(p) * idf.apply(p.appid());
            if (w > 0) v.put(p.appid(), w);
        }
        return v;
    }

    static double similarity(Map<Long, Double> a, Map<Long, Double> b) {
        long common = a.keySet().stream().filter(b::containsKey).count();
        return Sparse.cosine(a, b) * common / (common + SHRINK);
    }
}

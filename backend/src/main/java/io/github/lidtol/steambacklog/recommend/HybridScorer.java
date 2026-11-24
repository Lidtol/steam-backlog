package io.github.lidtol.steambacklog.recommend;

import io.github.lidtol.steambacklog.recommend.ContentScorer.Match;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * «¿Qué juegos me recomiendas?» juntando el colaborativo ({@link SimilarScorer}) y el de contenido
 * ({@link ContentScorer}). El colaborativo acierta más cuando tiene con quién compararte, pero sin vecinos no
 * devuelve nada; el de contenido siempre tiene algo que decir.
 * <ol>
 *   <li>Cada lista se normaliza dividiendo por su mejor puntuación: tienen escalas distintas (el colaborativo suma
 *       horas × IDF, el de contenido es un coseno) y así el mejor de cada una vale 1.</li>
 *   <li>Peso del colaborativo = vecinos / (vecinos + {@value #K}); el resto, para el de contenido. Es la misma idea
 *       que el n/(n + 3) del parecido entre perfiles: con pocos datos no te fías del todo. Sin vecinos manda solo el
 *       contenido; con {@value #K}, mitad y mitad; con 20, el colaborativo pesa 0,8.</li>
 *   <li>Un juego que sale en las dos listas suma las dos partes. Su origen es la que más aporta.</li>
 *   <li>MMR con las etiquetas para que la lista sea variada, como en el colaborativo.</li>
 *   <li>Explicación: los juegos tuyos a los que más se parece (igual para los dos orígenes) y, si viene del
 *       contenido, las etiquetas tuyas que más encajan.</li>
 * </ol>
 */
public final class HybridScorer {

    /** Perfiles parecidos que hacen falta para que el colaborativo pese la mitad. */
    public static final double K = 5;
    /** Origen: lo han jugado perfiles parecidos al tuyo. */
    public static final String NEIGHBORS = "vecinos";
    /** Origen: sus etiquetas encajan con lo que juegas. */
    public static final String CONTENT = "contenido";
    /** Cuántos candidatos de cada lista entran en la mezcla, por cada resultado que se pide. */
    public static final int POOL = 3;

    /**
     * {@code source}: {@value #NEIGHBORS} o {@value #CONTENT}. {@code players} y {@code hours}: como en el
     * colaborativo (0 si ningún perfil parecido lo ha jugado). {@code because}: juegos tuyos a los que se parece.
     * {@code tags}: etiquetas de tu perfil que más encajan (vacía si viene de los vecinos).
     */
    public record Suggestion(long appid, String name, double score, String source, int players, double hours,
                             List<String> because, List<String> tags) {}

    /** {@code weight}: cuánto ha pesado el colaborativo, entre 0 y 1. */
    public record Result(int neighbors, double weight, List<Suggestion> games) {}

    private HybridScorer() {}

    /** vecinos / (vecinos + K): 0 sin vecinos, 0,5 con K y tiende a 1 con muchos. */
    public static double weight(int neighbors, double k) {
        return neighbors <= 0 ? 0 : neighbors / (neighbors + k);
    }

    /**
     * @param collab lo que devuelve {@link SimilarScorer} (pedido con más resultados que {@code limit}, para tener
     *               donde elegir)
     * @param content lo que devuelve {@link ContentScorer}, también con más resultados
     * @param liked tus juegos jugados y no abandonados, para explicar
     * @param tags etiquetas de un appid, de más a menos votada (vacía si no se conocen)
     */
    public static Result mix(SimilarScorer.Result collab, List<Match> content, List<Played> liked,
                             Function<Long, List<String>> tags, double k, int limit) {
        double w = weight(collab.neighbors(), k);
        double maxCollab = collab.games().stream().mapToDouble(SimilarScorer.Suggestion::score).max().orElse(0);
        double maxContent = content.stream().mapToDouble(Match::score).max().orElse(0);

        Map<Long, Double> fromCollab = new HashMap<>(), fromContent = new HashMap<>();
        if (maxCollab > 0) collab.games().forEach(s -> fromCollab.put(s.appid(), w * s.score() / maxCollab));
        if (maxContent > 0) content.forEach(m -> fromContent.put(m.appid(), (1 - w) * m.score() / maxContent));

        Map<Long, SimilarScorer.Suggestion> collabById = new HashMap<>();
        collab.games().forEach(s -> collabById.put(s.appid(), s));
        Map<Long, Match> contentById = new HashMap<>();
        content.forEach(m -> contentById.put(m.appid(), m));
        Set<Long> ids = new LinkedHashSet<>(collabById.keySet());
        ids.addAll(contentById.keySet());

        List<Suggestion> ranked = ids.stream()
                .map(id -> {
                    double c = fromCollab.getOrDefault(id, 0.0), t = fromContent.getOrDefault(id, 0.0);
                    SimilarScorer.Suggestion s = collabById.get(id);
                    Match m = contentById.get(id);
                    String source = c >= t ? NEIGHBORS : CONTENT;
                    return new Suggestion(id, s != null ? s.name() : m.name(), c + t, source,
                            s == null ? 0 : s.players(), s == null ? 0 : s.hours(), List.of(),
                            source.equals(CONTENT) ? m.tags() : List.of());
                })
                .filter(s -> s.score() > 0) // sin vecinos, lo del colaborativo pesa 0
                .sorted(Comparator.comparingDouble(Suggestion::score).reversed().thenComparingLong(Suggestion::appid))
                .toList();

        Map<Long, List<String>> tagCache = new HashMap<>();
        Function<Long, List<String>> tagsOf = id -> tagCache.computeIfAbsent(id, tags);
        Map<Long, Map<String, Double>> mmrVectors = new HashMap<>();
        Function<Long, Map<String, Double>> vectorOf =
                id -> mmrVectors.computeIfAbsent(id, i -> SimilarScorer.plainVector(tagsOf.apply(i)));
        List<Suggestion> varied = Mmr.rerank(ranked, Suggestion::score,
                (a, b) -> Sparse.cosine(vectorOf.apply(a.appid()), vectorOf.apply(b.appid())), SimilarScorer.MMR_LAMBDA);
        List<Suggestion> chosen = varied.subList(0, Math.min(limit, varied.size()));

        Map<Long, List<String>> because = SimilarScorer.because(chosen.stream().map(Suggestion::appid).toList(),
                liked, tagsOf);
        List<Suggestion> out = chosen.stream()
                .map(s -> new Suggestion(s.appid(), s.name(), s.score(), s.source(), s.players(), s.hours(),
                        because.get(s.appid()), s.tags()))
                .toList();
        return new Result(collab.neighbors(), w, out);
    }
}

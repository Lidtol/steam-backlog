package io.github.lidtol.steambacklog.recommend;

import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Popularity;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Comparar tu biblioteca con la de otro perfil: cuánto os parecéis, qué tenéis en común y qué juegos suyos te
 * encajarían. Reutiliza las dos medidas del recomendador:
 * <ul>
 *   <li>Compatibilidad: el parecido entre perfiles del colaborativo ({@link SimilarScorer#similarity}), coseno de
 *       log(1 + horas) × IDF con el encogimiento por pocos juegos en común. El IDF va suavizado,
 *       ln(1 + perfiles / perfiles que lo tienen): el del colaborativo vale 0 para lo que tienen todos, y con pocos
 *       perfiles guardados eso es casi todo lo que tenéis en común, justo lo que aquí importa. Así lo popular pesa
 *       menos, pero sigue contando.</li>
 *   <li>Juegos suyos que te encajarían: los que ha jugado y tú no tienes, ordenados por afinidad de etiquetas con tu
 *       perfil de gustos ({@link TasteProfile}); a igual afinidad (o sin etiquetas), por cuánto los ha jugado.</li>
 * </ul>
 */
public final class Compare {

    /** Un juego que tenéis los dos, con los minutos de cada uno. */
    public record Common(long appid, String name, long myMinutes, long theirMinutes) {}

    /** Un juego suyo que no tienes. {@code affinity}: coseno con tu perfil (0 si no se conocen sus etiquetas). */
    public record Pick(long appid, String name, long theirMinutes, double affinity, List<String> reasons) {}

    /**
     * {@code compatibility}: de 0 a 1. {@code commonCount}: cuántos juegos tenéis los dos (la lista {@code common}
     * puede venir recortada).
     */
    public record Result(double compatibility, int commonCount, List<Common> common, List<Pick> forYou) {}

    static final int COMMON_LIMIT = 20;
    static final int PICKS_LIMIT = 10;

    private Compare() {}

    /** ln(1 + perfiles / perfiles que lo tienen): menos para lo popular, pero nunca 0. */
    static double smoothIdf(SimilarScorer.Popularity popularity, long appid) {
        return Math.log1p((double) popularity.profiles() / Math.max(1, popularity.owners().apply(appid)));
    }

    /**
     * @param mine tu biblioteca, con el estado de cada juego (los abandonados no cuentan como gusto)
     * @param theirs la suya, igual
     * @param popularity para el IDF de la compatibilidad
     * @param isGame false para lo que la tienda dice que no es un juego
     * @param tags etiquetas de cada appid (vacía si no se conocen)
     * @param myGames tu biblioteca para el perfil de gustos
     */
    public static Result of(List<Played> mine, List<Played> theirs, Popularity popularity, Predicate<Long> isGame,
                            Function<Long, List<String>> tags, List<TasteProfile.Game> myGames, Instant now) {
        Function<Long, Double> idf = id -> smoothIdf(popularity, id);
        double compatibility = SimilarScorer.similarity(SimilarScorer.vector(mine, idf), SimilarScorer.vector(theirs, idf));

        Map<Long, Played> myById = mine.stream().collect(Collectors.toMap(Played::appid, p -> p, (a, b) -> a));
        List<Common> common = theirs.stream()
                .filter(p -> myById.containsKey(p.appid()))
                .sorted(Comparator.comparingDouble((Played p) ->
                                -SimilarScorer.rating(p.minutes()) * SimilarScorer.rating(myById.get(p.appid()).minutes()))
                        .thenComparing(Played::name, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(p -> new Common(p.appid(), p.name(), myById.get(p.appid()).minutes(), p.minutes()))
                .toList();

        List<Played> candidates = theirs.stream()
                .filter(p -> !myById.containsKey(p.appid()) && SimilarScorer.rating(p) > 0 && isGame.test(p.appid()))
                .toList();
        Map<Long, List<String>> allTags = new HashMap<>();
        myGames.forEach(g -> allTags.put(g.appid(), tags.apply(g.appid())));
        candidates.forEach(p -> allTags.put(p.appid(), tags.apply(p.appid())));
        Map<Long, Map<String, Double>> vectors = TfIdf.vectors(allTags);
        Map<String, Double> profile = TasteProfile.of(myGames, vectors, now);
        List<Pick> picks = candidates.stream()
                .map(p -> {
                    Map<String, Double> v = vectors.getOrDefault(p.appid(), Map.of());
                    return new Pick(p.appid(), p.name(), p.minutes(), Math.max(0, Sparse.cosine(profile, v)),
                            TasteProfile.reasons(profile, v, 3));
                })
                .sorted(Comparator.comparingDouble(Pick::affinity).reversed()
                        .thenComparing(Comparator.comparingLong(Pick::theirMinutes).reversed()))
                .limit(PICKS_LIMIT)
                .toList();
        return new Result(compatibility, common.size(), common.subList(0, Math.min(COMMON_LIMIT, common.size())), picks);
    }
}

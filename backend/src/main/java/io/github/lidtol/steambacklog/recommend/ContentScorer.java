package io.github.lidtol.steambacklog.recommend;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * ¿Qué juegos que no tengo encajan con lo que juego? Recomendación por contenido sobre el catálogo: no necesita a nadie
 * más, así que funciona aunque no tengas amigos públicos ni haya perfiles parecidos (el «arranque en frío» del
 * colaborativo).
 * <ol>
 *   <li>Los vectores TF-IDF de etiquetas se calculan sobre tus juegos y los candidatos juntos: una etiqueta que tiene
 *       todo el catálogo no distingue nada.</li>
 *   <li>Tu perfil es el mismo que el del backlog ({@link TasteProfile}): lo jugado, pesado por horas y estado.</li>
 *   <li>Puntuación = coseno entre tu perfil y el juego.</li>
 * </ol>
 * Qué es candidato (un juego, con bastantes reseñas) lo decide quien lo llama: aquí solo se quitan los que ya tienes.
 */
public final class ContentScorer {

    /** Un juego del catálogo que se puede recomendar. */
    public record Candidate(long appid, String name, List<String> tags) {}

    /** {@code tags}: las etiquetas que más pesan en el parecido con tu perfil, para explicarlo. */
    public record Match(long appid, String name, double score, List<String> tags) {}

    static final int REASONS = 3;

    private ContentScorer() {}

    /**
     * @param mine tu biblioteca entera (lo que ya tienes no se recomienda)
     * @param tags etiquetas de tus juegos, de más a menos votada (vacía si no se conocen)
     * @return los {@code limit} candidatos que más se parecen a tu perfil, el mejor primero; los que no se parecen
     *         nada no salen
     */
    public static List<Match> recommend(List<TasteProfile.Game> mine, Function<Long, List<String>> tags,
                                        List<Candidate> candidates, Instant now, int limit) {
        return recommend(mine, tags, candidates, Map.of(), now, limit);
    }

    /**
     * Como {@link #recommend(List, Function, List, Instant, int)}, con tus «me gusta» y «no me interesa»: entran en el
     * perfil ({@link TasteProfile#withFeedback}) y lo que no te interesa no se recomienda.
     *
     * @param feedback appid → 1 (me gusta) o -1 (no me interesa); {@code tags} tiene que saber también sus etiquetas
     */
    public static List<Match> recommend(List<TasteProfile.Game> mine, Function<Long, List<String>> tags,
                                        List<Candidate> candidates, Map<Long, Integer> feedback, Instant now,
                                        int limit) {
        Set<Long> owned = new HashSet<>();
        mine.forEach(g -> owned.add(g.appid()));
        List<Candidate> fresh = candidates.stream()
                .filter(c -> !owned.contains(c.appid()) && feedback.getOrDefault(c.appid(), 0) >= 0)
                .toList();

        Map<Long, List<String>> docs = new HashMap<>();
        mine.forEach(g -> docs.put(g.appid(), tags.apply(g.appid())));
        feedback.keySet().forEach(id -> docs.putIfAbsent(id, tags.apply(id)));
        fresh.forEach(c -> docs.put(c.appid(), c.tags()));
        Map<Long, Map<String, Double>> vectors = TfIdf.vectors(docs);
        Map<String, Double> profile = TasteProfile.withFeedback(TasteProfile.of(mine, vectors, now), feedback, vectors);

        List<Match> out = new ArrayList<>();
        for (Candidate c : fresh) {
            Map<String, Double> v = vectors.getOrDefault(c.appid(), Map.of());
            double score = Sparse.cosine(profile, v);
            if (score > 0) out.add(new Match(c.appid(), c.name(), score, TasteProfile.reasons(profile, v, REASONS)));
        }
        // a igualdad, el appid más bajo: que salga siempre lo mismo
        out.sort(Comparator.comparingDouble(Match::score).reversed().thenComparingLong(Match::appid));
        return out.subList(0, Math.min(limit, out.size()));
    }
}

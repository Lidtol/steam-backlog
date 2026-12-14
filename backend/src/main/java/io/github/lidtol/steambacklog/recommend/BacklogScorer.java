package io.github.lidtol.steambacklog.recommend;

import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.steam.SteamSource.Reviews;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * ¿Qué juego de mi backlog me va a gustar más? Recomendación por contenido sobre las etiquetas de Steam.
 * <ol>
 *   <li>Cada juego es un vector TF-IDF de sus etiquetas: pesan más las más votadas del juego y las que tienes
 *       en pocos juegos (las que tiene casi todo, como "Indie" o "Singleplayer", acaban valiendo casi 0).</li>
 *   <li>Tu perfil ({@link TasteProfile}) es la suma de los juegos que has jugado, ponderada por log(1 + horas):
 *       ×1,5 si lo has pasado y en negativo si lo abandonaste. Lo jugado hace tiempo pesa menos: tus gustos
 *       cambian.</li>
 *   <li>Afinidad = coseno entre el perfil (sin contar el propio juego) y el juego.</li>
 *   <li>Preferencia aprendida de los duelos: regresión logística (Bradley-Terry) sobre la diferencia de
 *       etiquetas entre ganador y perdedor, que dice qué etiquetas eliges cuando tienes que elegir.</li>
 *   <li>Calidad: límite inferior de Wilson de las reseñas, que no se fía de porcentajes con pocas reseñas.</li>
 *   <li>Se suma un empujón a lo que ya estás jugando, a lo que has abierto hace poco y un poco de azar.</li>
 *   <li>Si lo pides, también a lo que te queda poco para acabar (según la duración estimada).</li>
 *   <li>Por último, MMR para que el principio de la lista no sean cinco juegos casi iguales.</li>
 * </ol>
 */
public final class BacklogScorer {

    /**
     * Juego de la biblioteca. {@code tags} y {@code reviews} son null si no se conocen. {@code lastPlayed}: segundos
     * desde 1970 (0 si nunca o no se sabe). {@code duration}: horas que se tarda en pasarlo, null si no se sabe.
     */
    public record Item(long appid, long minutes, Status status, List<String> tags, Reviews reviews,
                       long lastPlayed, Double duration) {

        public Item(long appid, long minutes, Status status, List<String> tags, Reviews reviews) {
            this(appid, minutes, status, tags, reviews, 0, null);
        }
    }

    public record DuelResult(long winner, long loser) {}

    /**
     * {@code reasons}: etiquetas que más aportan a la afinidad, para explicar la recomendación.
     * {@code duration}: horas estimadas para pasarlo (null si no se sabe).
     */
    public record Scored(long appid, double score, double affinity, List<String> reasons, Double duration) {}

    public static final Set<Status> CANDIDATE = EnumSet.of(Status.SIN_TOCAR, Status.PENDIENTE, Status.JUGANDO);

    static final double W_AFFINITY = 0.5;
    static final double W_DUELS = 0.2;
    static final double W_QUALITY = 0.15;
    static final double W_PLAYING = 0.1;
    /** Empujón a lo que has abierto hace poco: lo tienes fresco y es más fácil retomarlo. */
    static final double W_RECENT = 0.1;
    /** Peso de "me queda poco" cuando se piden juegos cortos. */
    static final double W_SHORT = 0.3;
    static final double MMR_LAMBDA = 0.85;
    /** Calidad que se supone a un juego sin reseñas conocidas. */
    public static final double UNKNOWN_QUALITY = 0.5;
    /** "Cortedad" que se supone a un juego de duración desconocida (como uno al que le quedan unas 23 h). */
    static final double UNKNOWN_SHORTNESS = 0.3;
    /** En cuántos días pasa a valer la mitad el empujón por haberlo abierto hace poco. */
    static final double RECENT_HALF_LIFE_DAYS = 30;
    /** Horas restantes con las que un juego vale 0,5 de "cortedad". */
    static final double SHORT_HOURS = 10;

    private BacklogScorer() {}

    public static List<Scored> score(List<Item> items, List<DuelResult> duels, double explore, Random random) {
        return score(items, duels, explore, false, Instant.now(), random);
    }

    /**
     * @param preferShort favorecer los juegos a los que les queda poco para acabar
     * @param now momento con el que se calcula hace cuánto se jugó cada juego
     */
    public static List<Scored> score(List<Item> items, List<DuelResult> duels, double explore, boolean preferShort,
                                     Instant now, Random random) {
        return score(items, duels, explore, preferShort, Map.of(), now, random);
    }

    /**
     * Como {@link #score(List, List, double, boolean, Instant, Random)}, con tus «me gusta» y «no me interesa»: entran
     * en el perfil ({@link TasteProfile#withFeedback}) y lo que no te interesa deja de ser candidato.
     *
     * @param feedback appid → 1 (me gusta) o -1 (no me interesa)
     */
    public static List<Scored> score(List<Item> items, List<DuelResult> duels, double explore, boolean preferShort,
                                     Map<Long, Integer> feedback, Instant now, Random random) {
        Map<Long, Map<String, Double>> vectors = tfidf(items);
        Map<String, Double> profile = TasteProfile.withFeedback(
                TasteProfile.of(items.stream().map(BacklogScorer::game).toList(), vectors, now), feedback, vectors);
        Map<String, Double> duelWeights = learnFromDuels(duels, vectors);

        List<Scored> scored = new ArrayList<>();
        for (Item it : items) {
            int opinion = feedback.getOrDefault(it.appid(), 0);
            if (!CANDIDATE.contains(it.status()) || opinion < 0) continue;
            Map<String, Double> v = vectors.getOrDefault(it.appid(), Map.of());
            // el propio juego no cuenta en su afinidad (ni su «me gusta»): si no, se recomendaría a sí mismo
            Map<String, Double> own = Sparse.plus(profile, -weight(it, now) - TasteProfile.FEEDBACK_WEIGHT * opinion, v);
            double affinity = Sparse.cosine(own, v);
            double score = W_AFFINITY * affinity
                    + W_DUELS * Math.tanh(Sparse.dot(duelWeights, v))
                    + W_QUALITY * (it.reviews() == null ? UNKNOWN_QUALITY : wilson(it.reviews()))
                    + W_PLAYING * (it.status() == Status.JUGANDO ? 1 : 0)
                    + W_RECENT * decay(it.lastPlayed(), now, RECENT_HALF_LIFE_DAYS)
                    + (preferShort ? W_SHORT * shortness(it) : 0)
                    + explore * random.nextDouble();
            scored.add(new Scored(it.appid(), score, affinity, TasteProfile.reasons(own, v, 3), it.duration()));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        return Mmr.rerank(scored, Scored::score,
                (a, b) -> Sparse.cosine(vectors.getOrDefault(a.appid(), Map.of()), vectors.getOrDefault(b.appid(), Map.of())),
                MMR_LAMBDA);
    }

    /** Peso del juego en tu perfil (ver {@link TasteProfile#weight}). */
    static double weight(Item it, Instant now) {
        return TasteProfile.weight(game(it), now);
    }

    static double decay(long lastPlayed, Instant now, double halfLifeDays) {
        return TasteProfile.decay(lastPlayed, now, halfLifeDays);
    }

    private static TasteProfile.Game game(Item it) {
        return new TasteProfile.Game(it.appid(), it.minutes(), it.status(), it.lastPlayed());
    }

    /** Horas que le quedan: la duración estimada menos lo jugado, nunca menos de 0. null si no se sabe lo que dura. */
    public static Double hoursLeft(Item it) {
        return it.duration() == null ? null : Math.max(0, it.duration() - it.minutes() / 60.0);
    }

    /**
     * Si cabe en las {@code hours} que tienes para jugar. Lo que no se sabe cuánto dura cabe: descartarlo dejaría
     * fuera casi todo en una biblioteca recién cargada, y el selector ya lo avisa.
     */
    public static boolean fits(Item it, double hours) {
        Double left = hoursLeft(it);
        return left == null || left <= hours;
    }

    /** Entre 0 y 1: más cuanto menos le queda. Lo que ya has jugado se descuenta de la duración. */
    static double shortness(Item it) {
        if (it.duration() == null) return UNKNOWN_SHORTNESS;
        double left = Math.max(0.5, it.duration() - it.minutes() / 60.0);
        return 1 / (1 + left / SHORT_HOURS);
    }

    /** Vectores TF-IDF de las etiquetas de la biblioteca (ver {@link TfIdf}); los juegos sin etiquetas no tienen. */
    static Map<Long, Map<String, Double>> tfidf(List<Item> items) {
        Map<Long, List<String>> tags = new HashMap<>();
        for (Item it : items) tags.put(it.appid(), it.tags());
        return TfIdf.vectors(tags);
    }

    /**
     * Regresión logística sin término independiente sobre x = etiquetas(ganador) − etiquetas(perdedor), con
     * regularización L2 para que pocos duelos no den pesos exagerados. Descenso de gradiente simple.
     */
    static Map<String, Double> learnFromDuels(List<DuelResult> duels, Map<Long, Map<String, Double>> vectors) {
        List<Map<String, Double>> xs = new ArrayList<>();
        for (DuelResult d : duels) {
            Map<String, Double> w = vectors.get(d.winner()), l = vectors.get(d.loser());
            if (w != null && l != null) xs.add(Sparse.plus(w, -1, l));
        }
        Map<String, Double> theta = new HashMap<>();
        if (xs.isEmpty()) return theta;
        final double rate = 1.0, l2 = 0.05;
        for (int iter = 0; iter < 300; iter++) {
            Map<String, Double> grad = new HashMap<>();
            theta.forEach((k, v) -> grad.put(k, l2 * v));
            for (Map<String, Double> x : xs) {
                double p = 1 / (1 + Math.exp(-Sparse.dot(theta, x))); // probabilidad de que gane el que ganó
                double k = -(1 - p) / xs.size();
                x.forEach((tag, v) -> grad.merge(tag, k * v, Double::sum));
            }
            grad.forEach((tag, g) -> theta.merge(tag, -rate * g, Double::sum));
        }
        return theta;
    }

    /** Límite inferior del intervalo de Wilson al 95 % para la proporción de reseñas positivas. */
    public static double wilson(Reviews r) {
        double n = r.positive() + r.negative();
        if (n == 0) return UNKNOWN_QUALITY;
        double z = 1.96, p = r.positive() / n, z2 = z * z;
        return (p + z2 / (2 * n) - z * Math.sqrt((p * (1 - p) + z2 / (4 * n)) / n)) / (1 + z2 / n);
    }
}

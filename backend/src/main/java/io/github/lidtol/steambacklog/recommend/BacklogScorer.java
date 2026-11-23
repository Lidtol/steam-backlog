package io.github.lidtol.steambacklog.recommend;

import io.github.lidtol.steambacklog.steam.SteamSource.Reviews;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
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
 *   <li>Tu perfil es la suma de los juegos que has jugado, ponderada por log(1 + horas): ×1,5 si lo has
 *       pasado y en negativo si lo abandonaste. Lo jugado hace tiempo pesa menos: tus gustos cambian.</li>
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
    public record Item(long appid, long minutes, String status, List<String> tags, Reviews reviews,
                       long lastPlayed, Double duration) {

        public Item(long appid, long minutes, String status, List<String> tags, Reviews reviews) {
            this(appid, minutes, status, tags, reviews, 0, null);
        }
    }

    public record DuelResult(long winner, long loser) {}

    /**
     * {@code reasons}: etiquetas que más aportan a la afinidad, para explicar la recomendación.
     * {@code duration}: horas estimadas para pasarlo (null si no se sabe).
     */
    public record Scored(long appid, double score, double affinity, List<String> reasons, Double duration) {}

    public static final Set<String> CANDIDATE = Set.of("sin_tocar", "pendiente", "jugando");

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
    /** En cuántos días pierde la mitad de su peso en el perfil un juego que no abres. */
    static final double PROFILE_HALF_LIFE_DAYS = 180;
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
        Map<Long, Map<String, Double>> vectors = tfidf(items);
        Map<String, Double> profile = new HashMap<>();
        for (Item it : items) profile = Sparse.plus(profile, weight(it, now), vectors.getOrDefault(it.appid(), Map.of()));
        Map<String, Double> duelWeights = learnFromDuels(duels, vectors);

        List<Scored> scored = new ArrayList<>();
        for (Item it : items) {
            if (!CANDIDATE.contains(it.status())) continue;
            Map<String, Double> v = vectors.getOrDefault(it.appid(), Map.of());
            // el propio juego no cuenta en su afinidad: si no, lo muy jugado se recomendaría a sí mismo
            Map<String, Double> own = Sparse.plus(profile, -weight(it, now), v);
            double affinity = Sparse.cosine(own, v);
            double score = W_AFFINITY * affinity
                    + W_DUELS * Math.tanh(Sparse.dot(duelWeights, v))
                    + W_QUALITY * (it.reviews() == null ? UNKNOWN_QUALITY : wilson(it.reviews()))
                    + W_PLAYING * (it.status().equals("jugando") ? 1 : 0)
                    + W_RECENT * decay(it.lastPlayed(), now, RECENT_HALF_LIFE_DAYS)
                    + (preferShort ? W_SHORT * shortness(it) : 0)
                    + explore * random.nextDouble();
            scored.add(new Scored(it.appid(), score, affinity, reasons(own, v), it.duration()));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        return Mmr.rerank(scored, Scored::score,
                (a, b) -> Sparse.cosine(vectors.getOrDefault(a.appid(), Map.of()), vectors.getOrDefault(b.appid(), Map.of())),
                MMR_LAMBDA);
    }

    /**
     * Peso del juego en el perfil del usuario: log(1 + horas) según el estado y multiplicado por un factor entre
     * 0,5 (lo jugaste hace mucho, o Steam no sabe cuándo) y 1 (lo has jugado hoy).
     */
    static double weight(Item it, Instant now) {
        if (it.minutes() <= 0) return 0;
        double w = Math.log1p(it.minutes() / 60.0) * (0.5 + 0.5 * decay(it.lastPlayed(), now, PROFILE_HALF_LIFE_DAYS));
        return switch (it.status()) {
            case "pasado" -> 1.5 * w;
            case "abandonado" -> -w;
            default -> w;
        };
    }

    /** 1 si se jugó ahora mismo, 0,5 tras {@code halfLifeDays} días, 0,25 tras el doble... y 0 si nunca. */
    static double decay(long lastPlayed, Instant now, double halfLifeDays) {
        if (lastPlayed <= 0) return 0;
        double days = Math.max(0, now.getEpochSecond() - lastPlayed) / 86400.0;
        return Math.pow(0.5, days / halfLifeDays);
    }

    /** Entre 0 y 1: más cuanto menos le queda. Lo que ya has jugado se descuenta de la duración. */
    static double shortness(Item it) {
        if (it.duration() == null) return UNKNOWN_SHORTNESS;
        double left = Math.max(0.5, it.duration() - it.minutes() / 60.0);
        return 1 / (1 + left / SHORT_HOURS);
    }

    /**
     * TF: las etiquetas vienen de más a menos votada, la i-ésima pesa 1/√(i+1).
     * IDF: ln((N+1)/(df+1)), que vale 0 para una etiqueta presente en todos los juegos.
     * Los vectores salen normalizados (longitud 1).
     */
    static Map<Long, Map<String, Double>> tfidf(List<Item> items) {
        List<Item> docs = items.stream().filter(it -> it.tags() != null && !it.tags().isEmpty()).toList();
        Map<String, Integer> df = new HashMap<>();
        for (Item it : docs) Set.copyOf(it.tags()).forEach(t -> df.merge(t, 1, Integer::sum));
        Map<Long, Map<String, Double>> out = new HashMap<>();
        for (Item it : docs) {
            Map<String, Double> v = new HashMap<>();
            for (int i = 0; i < it.tags().size(); i++) {
                String tag = it.tags().get(i);
                double idf = Math.log((docs.size() + 1.0) / (df.get(tag) + 1.0));
                if (idf > 0) v.putIfAbsent(tag, idf / Math.sqrt(i + 1));
            }
            out.put(it.appid(), Sparse.normalized(v));
        }
        return out;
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

    private static List<String> reasons(Map<String, Double> profile, Map<String, Double> v) {
        return v.entrySet().stream()
                .map(e -> Map.entry(e.getKey(), e.getValue() * profile.getOrDefault(e.getKey(), 0.0)))
                .filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(3)
                .map(Map.Entry::getKey)
                .toList();
    }
}

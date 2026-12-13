package io.github.lidtol.steambacklog.recommend;

import io.github.lidtol.steambacklog.model.Status;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tus gustos como un vector de etiquetas: la suma de los vectores TF-IDF de los juegos que has jugado, cada uno con
 * su peso. Lo usan el backlog (afinidad con lo que ya tienes) y el recomendador por contenido (afinidad con lo que
 * no tienes), así los dos entienden lo mismo por «lo que te gusta».
 */
public final class TasteProfile {

    /** Un juego tuyo: horas, estado (null si no se sabe) y última partida en segundos desde 1970 (0 si no se sabe). */
    public record Game(long appid, long minutes, Status status, long lastPlayed) {}

    /**
     * Lo que pesa en el perfil un «me gusta» (suma) o un «no me interesa» (resta): como unas 10 h jugadas. Bastante
     * para mover a los parecidos, sin que una opinión pese más que lo que de verdad juegas.
     */
    public static final double FEEDBACK_WEIGHT = Math.log1p(10);

    /** En cuántos días pierde la mitad de su peso en el perfil un juego que no abres. */
    static final double HALF_LIFE_DAYS = 180;

    private TasteProfile() {}

    /**
     * Peso del juego en el perfil del usuario: log(1 + horas), ×1,5 si lo has pasado y en negativo si lo
     * abandonaste, multiplicado por un factor entre 0,5 (lo jugaste hace mucho, o Steam no sabe cuándo) y 1 (lo has
     * jugado hoy): tus gustos cambian.
     */
    public static double weight(Game g, Instant now) {
        if (g.minutes() <= 0) return 0;
        double w = Math.log1p(g.minutes() / 60.0) * (0.5 + 0.5 * decay(g.lastPlayed(), now, HALF_LIFE_DAYS));
        return switch (g.status()) {
            case PASADO -> 1.5 * w;
            case ABANDONADO -> -w;
            case null, default -> w;
        };
    }

    /** 1 si se jugó ahora mismo, 0,5 tras {@code halfLifeDays} días, 0,25 tras el doble... y 0 si nunca. */
    static double decay(long lastPlayed, Instant now, double halfLifeDays) {
        if (lastPlayed <= 0) return 0;
        double days = Math.max(0, now.getEpochSecond() - lastPlayed) / 86400.0;
        return Math.pow(0.5, days / halfLifeDays);
    }

    /** Σ peso × vector de cada juego, en el orden de la lista. Los juegos sin vector (sin etiquetas) no suman. */
    public static Map<String, Double> of(List<Game> games, Map<Long, Map<String, Double>> vectors, Instant now) {
        Map<String, Double> profile = new HashMap<>();
        for (Game g : games) profile = Sparse.plus(profile, weight(g, now), vectors.getOrDefault(g.appid(), Map.of()));
        return profile;
    }

    /**
     * El perfil con tus opiniones: cada «me gusta» suma el vector del juego y cada «no me interesa» lo resta, con
     * {@link #FEEDBACK_WEIGHT}. Los juegos sin vector (sin etiquetas conocidas) no cambian nada.
     *
     * @param feedback appid → 1 (me gusta) o -1 (no me interesa)
     */
    public static Map<String, Double> withFeedback(Map<String, Double> profile, Map<Long, Integer> feedback,
                                                   Map<Long, Map<String, Double>> vectors) {
        Map<String, Double> out = profile;
        for (var e : feedback.entrySet()) {
            Map<String, Double> v = vectors.get(e.getKey());
            if (v != null) out = Sparse.plus(out, FEEDBACK_WEIGHT * Integer.signum(e.getValue()), v);
        }
        return out;
    }

    /**
     * Las {@code limit} etiquetas de {@code v} que más aportan a su parecido con el perfil (peso en el juego × peso
     * en el perfil), para explicar una recomendación.
     */
    public static List<String> reasons(Map<String, Double> profile, Map<String, Double> v, int limit) {
        return v.entrySet().stream()
                .map(e -> Map.entry(e.getKey(), e.getValue() * profile.getOrDefault(e.getKey(), 0.0)))
                .filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(limit)
                .map(Map.Entry::getKey)
                .toList();
    }
}

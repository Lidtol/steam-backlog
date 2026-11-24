package io.github.lidtol.steambacklog.recommend;

import io.github.lidtol.steambacklog.recommend.FakeSteamData.CatalogGame;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Perfiles sintéticos para que la evaluación tenga algo más que los 6 perfiles a mano del Steam falso.
 * <p>
 * Cada perfil tiene un gusto principal (uno de los {@link #GROUPS}), a veces un segundo gusto, unos cuantos superventas
 * que juega todo el mundo y algún juego comprado en rebajas sin abrir.
 * <p>
 * <b>Sesgo:</b> esto da por hecho que la gente se agrupa por gustos, que es justo lo que aprovecha el filtrado
 * colaborativo, así que favorece a SimilarScorer frente a «más populares». El ruido (segundo gusto, superventas,
 * horas al azar) lo suaviza, pero no lo quita. Por eso las cifras de estos perfiles se dan aparte de las del Steam
 * falso, nunca mezcladas sin avisar.
 */
final class TasteProfiles {

    /** Grupos de gustos con juegos del catálogo falso. Se solapan a propósito (Hollow Knight es souls y metroidvania). */
    static final Map<String, List<Long>> GROUPS = Map.of(
            "roguelikes", List.of(1145360L, 1145350L, 588650L, 311690L, 250900L, 1794680L, 632360L, 1313140L,
                    646570L, 2379780L, 1102190L, 1092790L),
            "souls", List.of(1245620L, 374320L, 814380L, 1627720L, 367520L, 1030300L, 268910L),
            "cozy", List.of(413150L, 972660L, 1055540L, 1135690L, 914800L, 1868140L, 1332010L, 1313140L),
            "coop", List.of(892970L, 548430L, 1966720L, 739630L, 322330L, 105600L, 728880L, 1426210L, 945360L,
                    582010L, 632360L),
            "metroidvania", List.of(588650L, 367520L, 1030300L, 1057090L, 813230L, 504230L, 2231450L, 268910L),
            "rpg", List.of(292030L, 489830L, 1086940L, 632470L, 1091500L, 1687950L, 1244090L, 391540L, 753640L));

    private TasteProfiles() {}

    /**
     * {@code perGroup} perfiles por grupo de gustos. Con la misma semilla salen siempre los mismos perfiles.
     *
     * @param catalog el catálogo falso: nombres y reseñas positivas (cuantas más, más probable que sea un superventas)
     */
    static Map<String, List<Played>> generate(int perGroup, long seed, Map<Long, CatalogGame> catalog) {
        Random random = new Random(seed);
        List<String> names = GROUPS.keySet().stream().sorted().toList(); // Map.of no tiene orden fijo
        List<CatalogGame> all = new ArrayList<>(catalog.values());
        Map<String, List<Played>> out = new LinkedHashMap<>();
        int n = 0;
        for (int i = 0; i < perGroup; i++) {
            for (String group : names) {
                Map<Long, Long> library = new LinkedHashMap<>();
                // Gusto principal: la mayoría de juegos del grupo, con muchas horas.
                for (long appid : GROUPS.get(group)) {
                    if (random.nextDouble() < 0.65) library.put(appid, played(random, 0.9, 25));
                }
                // Segundo gusto, a veces: un par de juegos de otro grupo, con menos horas.
                if (random.nextDouble() < 0.5) {
                    List<Long> other = GROUPS.get(names.get(random.nextInt(names.size())));
                    for (int j = 0; j < 2; j++) {
                        library.putIfAbsent(other.get(random.nextInt(other.size())), played(random, 0.8, 8));
                    }
                }
                // Superventas que tiene casi todo el mundo, sea cual sea su gusto.
                for (long appid : popular(random, all, 3)) library.putIfAbsent(appid, played(random, 0.6, 5));
                // Compras de rebajas sin abrir.
                for (int j = 0; j < 2; j++) library.putIfAbsent(all.get(random.nextInt(all.size())).appid(), 0L);

                List<Played> games = new ArrayList<>();
                library.forEach((appid, minutes) -> games.add(new Played(appid, catalog.get(appid).name(), minutes)));
                out.put("gen-%s-%02d".formatted(group, ++n), games);
            }
        }
        return out;
    }

    /** Minutos jugados: 0 con probabilidad {@code 1 - pPlayed}; si no, log-normal con esa mediana de horas. */
    private static long played(Random random, double pPlayed, double medianHours) {
        if (random.nextDouble() >= pPlayed) return 0;
        double hours = medianHours * Math.exp(0.9 * random.nextGaussian());
        return Math.max(1, Math.round(hours * 60));
    }

    /** {@code count} juegos distintos al azar, con probabilidad proporcional a √reseñas positivas. */
    private static Set<Long> popular(Random random, List<CatalogGame> all, int count) {
        double total = all.stream().mapToDouble(g -> Math.sqrt(g.positive())).sum();
        Set<Long> out = new LinkedHashSet<>();
        while (out.size() < count) {
            double r = random.nextDouble() * total;
            for (CatalogGame g : all) {
                r -= Math.sqrt(g.positive());
                if (r <= 0) {
                    out.add(g.appid());
                    break;
                }
            }
        }
        return out;
    }
}

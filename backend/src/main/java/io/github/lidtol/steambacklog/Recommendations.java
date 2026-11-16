package io.github.lidtol.steambacklog;

import io.github.lidtol.steambacklog.BacklogScorer.DuelResult;
import io.github.lidtol.steambacklog.BacklogScorer.Item;
import io.github.lidtol.steambacklog.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.SimilarScorer.Played;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Reúne de la base de datos y de Steam lo que necesitan los dos recomendadores. */
@Service
class Recommendations {

    static final int SIMILAR_LIMIT = 20;

    private final Libraries libraries;
    private final SteamSource steam;
    private final GameStatusRepo statuses;
    private final DuelRepo duels;

    Recommendations(Libraries libraries, SteamSource steam, GameStatusRepo statuses, DuelRepo duels) {
        this.libraries = libraries;
        this.steam = steam;
        this.statuses = statuses;
        this.duels = duels;
    }

    /**
     * Juegos de tu backlog ordenados por lo que más te puede apetecer. El estado es el elegido a mano o, si no
     * hay, el deducido por horas (el frontend afina con los logros, que solo conoce él).
     */
    List<Scored> backlog(String steamid, double explore) {
        Map<Long, String> manual = manualStatuses(steamid);
        List<Item> items = libraries.library(steamid).stream()
                .map(g -> new Item(
                        g.appid,
                        g.minutes,
                        manual.getOrDefault(g.appid, g.minutes == 0 ? "sin_tocar" : "pendiente"),
                        steam.knownTags(String.valueOf(g.appid)).orElse(null),
                        steam.knownReviews(String.valueOf(g.appid)).orElse(null)))
                .toList();
        List<DuelResult> results = duels.findBySteamid(steamid).stream()
                .map(d -> new DuelResult(d.winner, d.winner == d.appA ? d.appB : d.appA))
                .toList();
        return BacklogScorer.score(items, results, explore, new Random());
    }

    /** Juegos que no tienes y que han jugado (muchas horas) los perfiles más parecidos al tuyo. */
    SimilarScorer.Result similar(String steamid) {
        List<Played> mine = libraries.library(steamid).stream().map(Recommendations::played).toList();
        Set<Long> abandoned = manualStatuses(steamid).entrySet().stream()
                .filter(e -> e.getValue().equals("abandonado"))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        Map<String, List<Played>> others = new HashMap<>();
        libraries.others(steamid).forEach((id, games) -> others.put(id, games.stream().map(Recommendations::played).toList()));
        Map<Long, Map<String, Double>> tagCache = new HashMap<>();
        return SimilarScorer.recommend(mine, abandoned, others,
                appid -> tagCache.computeIfAbsent(appid, this::tagVector), SIMILAR_LIMIT);
    }

    private Map<Long, String> manualStatuses(String steamid) {
        Map<Long, String> out = new HashMap<>();
        statuses.findBySteamid(steamid).forEach(s -> out.put(s.appid, s.status));
        return out;
    }

    /** Vector sencillo de etiquetas (sin IDF), solo para que MMR sepa qué juegos se parecen. */
    private Map<String, Double> tagVector(long appid) {
        List<String> tags = steam.knownTags(String.valueOf(appid)).orElse(List.of());
        Map<String, Double> v = new HashMap<>();
        for (int i = 0; i < tags.size(); i++) v.putIfAbsent(tags.get(i), 1 / Math.sqrt(i + 1));
        return v;
    }

    private static Played played(OwnedGame g) {
        return new Played(g.appid, g.name, g.minutes);
    }
}

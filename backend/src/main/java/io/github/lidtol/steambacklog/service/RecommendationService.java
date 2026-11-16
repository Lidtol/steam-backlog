package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.DurationDto;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.recommend.BacklogScorer;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.DuelResult;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Item;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.recommend.SimilarScorer;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import io.github.lidtol.steambacklog.repository.DuelRepository;
import io.github.lidtol.steambacklog.steam.SteamSource;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Reúne de la base de datos y de Steam lo que necesitan los dos recomendadores. */
@Service
public class RecommendationService {

    static final int SIMILAR_LIMIT = 20;

    private final LibraryService libraries;
    private final StateService state;
    private final DurationService durations;
    private final SteamSource steam;
    private final DuelRepository duels;

    RecommendationService(LibraryService libraries, StateService state, DurationService durations, SteamSource steam,
                          DuelRepository duels) {
        this.libraries = libraries;
        this.state = state;
        this.durations = durations;
        this.steam = steam;
        this.duels = duels;
    }

    /**
     * Juegos de tu backlog ordenados por lo que más te puede apetecer. El estado es el elegido a mano o, si no
     * hay, el deducido por horas (el frontend afina con los logros, que solo conoce él).
     *
     * @param preferShort favorecer los juegos a los que les queda poco para acabar
     */
    public List<Scored> backlog(String steamid, double explore, boolean preferShort) {
        Map<Long, String> manual = state.manualStatuses(steamid);
        List<OwnedGame> library = libraries.library(steamid);
        Map<Long, DurationDto> duration = durations.estimate(library.stream().map(OwnedGame::getAppid).toList());
        List<Item> items = library.stream()
                .map(g -> new Item(
                        g.getAppid(),
                        g.getMinutes(),
                        manual.getOrDefault(g.getAppid(), g.getMinutes() == 0 ? "sin_tocar" : "pendiente"),
                        steam.knownTags(String.valueOf(g.getAppid())).orElse(null),
                        steam.knownReviews(String.valueOf(g.getAppid())).orElse(null),
                        g.getLastPlayed(),
                        duration.containsKey(g.getAppid()) ? duration.get(g.getAppid()).hours() : null))
                .toList();
        List<DuelResult> results = duels.findBySteamid(steamid).stream()
                .map(d -> new DuelResult(d.getWinner(), d.getLoser()))
                .toList();
        return BacklogScorer.score(items, results, explore, preferShort, Instant.now(), new Random());
    }

    /** Juegos que no tienes y que han jugado (muchas horas) los perfiles más parecidos al tuyo. */
    public SimilarScorer.Result similar(String steamid) {
        List<Played> mine = libraries.library(steamid).stream().map(RecommendationService::played).toList();
        Set<Long> abandoned = state.manualStatuses(steamid).entrySet().stream()
                .filter(e -> e.getValue().equals("abandonado"))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        Map<String, List<Played>> others = new HashMap<>();
        libraries.others(steamid).forEach((id, games) ->
                others.put(id, games.stream().map(RecommendationService::played).toList()));
        Map<Long, Map<String, Double>> tagCache = new HashMap<>();
        return SimilarScorer.recommend(mine, abandoned, others,
                appid -> tagCache.computeIfAbsent(appid, this::tagVector), SIMILAR_LIMIT);
    }

    /** Vector sencillo de etiquetas (sin IDF), solo para que MMR sepa qué juegos se parecen. */
    private Map<String, Double> tagVector(long appid) {
        List<String> tags = steam.knownTags(String.valueOf(appid)).orElse(List.of());
        Map<String, Double> v = new HashMap<>();
        for (int i = 0; i < tags.size(); i++) v.putIfAbsent(tags.get(i), 1 / Math.sqrt(i + 1));
        return v;
    }

    private static Played played(OwnedGame g) {
        return new Played(g.getAppid(), g.getName(), g.getMinutes());
    }
}

package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.DurationDto;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.recommend.BacklogScorer;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.DuelResult;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Item;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.recommend.SimilarScorer;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Popularity;
import io.github.lidtol.steambacklog.repository.DuelRepository;
import io.github.lidtol.steambacklog.repository.GameStatusRepository;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.steam.GameCatalog;
import io.github.lidtol.steambacklog.steam.SteamSource;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Reúne de la base de datos y de Steam lo que necesitan los dos recomendadores. */
@Service
public class RecommendationService {

    static final int SIMILAR_LIMIT = 20;

    private final LibraryService libraries;
    private final StatusService statuses;
    private final DurationService durations;
    private final SteamSource steam;
    private final DuelRepository duels;
    private final GameStatusRepository gameStatuses;
    private final OwnedGameRepository owned;
    private final GameCatalog catalog;
    private final EnrichmentService enrichment;
    private final int minCommonGames;

    RecommendationService(LibraryService libraries, StatusService statuses, DurationService durations, SteamSource steam,
                          DuelRepository duels, GameStatusRepository gameStatuses, OwnedGameRepository owned,
                          GameCatalog catalog, EnrichmentService enrichment,
                          @Value("${app.similar.min-common-games:" + SimilarScorer.MIN_COMMON_GAMES + "}") int minCommonGames) {
        this.libraries = libraries;
        this.statuses = statuses;
        this.durations = durations;
        this.steam = steam;
        this.duels = duels;
        this.gameStatuses = gameStatuses;
        this.owned = owned;
        this.catalog = catalog;
        this.enrichment = enrichment;
        this.minCommonGames = Math.max(1, minCommonGames);
    }

    /**
     * Juegos de tu backlog ordenados por lo que más te puede apetecer. El estado de cada juego lo decide
     * {@link io.github.lidtol.steambacklog.recommend.StatusResolver}: el elegido a mano o el deducido por horas y
     * logros (los pasados por logros ya no salen como candidatos).
     *
     * @param preferShort favorecer los juegos a los que les queda poco para acabar
     */
    public List<Scored> backlog(String steamid, double explore, boolean preferShort) {
        List<OwnedGame> library = libraries.library(steamid);
        Map<Long, String> status = statuses.statuses(steamid, library);
        Map<Long, DurationDto> duration = durations.estimate(library.stream().map(OwnedGame::getAppid).toList());
        List<Item> items = library.stream()
                .map(g -> new Item(
                        g.getAppid(),
                        g.getMinutes(),
                        status.get(g.getAppid()),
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

    /**
     * Juegos que no tienes y que han jugado (muchas horas) los perfiles más parecidos al tuyo. Solo se cargan las
     * bibliotecas de los perfiles que comparten contigo al menos {@code minCommonGames} juegos jugados; el IDF, en
     * cambio, se cuenta sobre todos los perfiles guardados.
     */
    public SimilarScorer.Result similar(String steamid) {
        List<OwnedGame> library = libraries.library(steamid);
        Set<Long> abandoned = statuses.statuses(steamid, library).entrySet().stream()
                .filter(e -> e.getValue().equals("abandonado"))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        List<Played> mine = library.stream().map(g -> played(g, null)).toList();
        List<Long> liked = library.stream()
                .filter(g -> g.getMinutes() > 0 && !abandoned.contains(g.getAppid()))
                .map(OwnedGame::getAppid)
                .toList();
        Map<String, List<OwnedGame>> neighbors = libraries.neighbors(steamid, liked, minCommonGames);

        // Estados que los vecinos que usan la app han elegido a mano: los abandonos no cuentan como positivos
        Map<String, Map<Long, String>> marked = new HashMap<>();
        if (!neighbors.isEmpty()) {
            gameStatuses.findBySteamidIn(neighbors.keySet()).forEach(st ->
                    marked.computeIfAbsent(st.getSteamid(), k -> new HashMap<>()).put(st.getAppid(), st.getStatus()));
        }
        Map<String, List<Played>> others = new HashMap<>();
        Set<Long> candidates = new HashSet<>();
        neighbors.forEach((id, games) -> {
            Map<Long, String> theirs = marked.getOrDefault(id, Map.of());
            others.put(id, games.stream().map(g -> played(g, theirs.get(g.getAppid()))).toList());
            games.forEach(g -> candidates.add(g.getAppid()));
        });

        Set<Long> all = new HashSet<>(candidates);
        library.forEach(g -> all.add(g.getAppid()));
        Map<Long, Integer> owners = new HashMap<>();
        if (!all.isEmpty()) owned.owners(all).forEach(c -> owners.put(c.appid(), (int) c.profiles()));
        Popularity popularity = new Popularity((int) owned.profilesWithGames(), id -> owners.getOrDefault(id, 0));

        Set<Long> notGames = catalog.notGames(candidates);
        Set<Long> withTags = new HashSet<>(candidates);
        withTags.addAll(liked);
        Map<Long, List<String>> tags = catalog.tagsOf(withTags);
        SimilarScorer.Result result = SimilarScorer.recommend(mine, abandoned, others, popularity,
                id -> !notGames.contains(id), id -> tags.getOrDefault(id, List.of()), SIMILAR_LIMIT);
        // Los recomendados sin etiquetas (de bibliotecas de amigos, que no se enriquecen) a la cola: la próxima vez
        // tendrán su «Porque se parece a...» y se sabrá si son un juego
        Map<Long, String> unknown = new HashMap<>();
        result.games().stream().filter(g -> !tags.containsKey(g.appid())).forEach(g -> unknown.put(g.appid(), g.name()));
        enrichment.enqueueSuggested(unknown);
        return result;
    }

    private static Played played(OwnedGame g, String status) {
        return new Played(g.getAppid(), g.getName(), g.getMinutes(), status);
    }
}

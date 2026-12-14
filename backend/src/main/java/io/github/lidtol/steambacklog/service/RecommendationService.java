package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.DurationDto;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.exception.InvalidDataException;
import io.github.lidtol.steambacklog.recommend.BacklogScorer;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.DuelResult;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Item;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.recommend.Compare;
import io.github.lidtol.steambacklog.recommend.ContentScorer;
import io.github.lidtol.steambacklog.recommend.ContentScorer.Candidate;
import io.github.lidtol.steambacklog.exception.NotFoundException;
import io.github.lidtol.steambacklog.recommend.HybridScorer;
import io.github.lidtol.steambacklog.recommend.LikeThis;
import io.github.lidtol.steambacklog.recommend.SimilarScorer;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Popularity;
import io.github.lidtol.steambacklog.recommend.TasteProfile;
import io.github.lidtol.steambacklog.repository.AppName;
import io.github.lidtol.steambacklog.repository.DuelRepository;
import io.github.lidtol.steambacklog.repository.GameStatusRepository;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.steam.GameCatalog;
import io.github.lidtol.steambacklog.steam.SteamSource.Reviews;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Reúne de la base de datos y de Steam lo que necesitan los dos recomendadores. */
@Service
public class RecommendationService {

    static final int SIMILAR_LIMIT = 20;
    /** Cuántos juegos devuelve «Parecidos a este». */
    static final int LIKE_THIS_LIMIT = 10;
    /** Mínimo de reseñas para que el recomendador por contenido proponga un juego: no recomendar desconocidos. */
    public static final long MIN_REVIEWS = 500;
    /** Cuántos candidatos del catálogo se cargan como mucho para el recomendador por contenido. */
    static final int CONTENT_CANDIDATES = 500;

    private final LibraryService libraries;
    private final StatusService statuses;
    private final DurationService durations;
    private final DuelRepository duels;
    private final GameStatusRepository gameStatuses;
    private final OwnedGameRepository owned;
    private final GameCatalog catalog;
    private final EnrichmentService enrichment;
    private final FeedbackService feedback;
    private final int minCommonGames;
    private final double hybridK;
    private final long minReviews;

    RecommendationService(LibraryService libraries, StatusService statuses, DurationService durations,
                          DuelRepository duels, GameStatusRepository gameStatuses, OwnedGameRepository owned,
                          GameCatalog catalog, EnrichmentService enrichment, FeedbackService feedback,
                          @Value("${app.similar.min-common-games:" + SimilarScorer.MIN_COMMON_GAMES + "}") int minCommonGames,
                          @Value("${app.hybrid.k:" + HybridScorer.K + "}") double hybridK,
                          @Value("${app.content.min-reviews:" + MIN_REVIEWS + "}") long minReviews) {
        this.libraries = libraries;
        this.statuses = statuses;
        this.durations = durations;
        this.duels = duels;
        this.gameStatuses = gameStatuses;
        this.owned = owned;
        this.catalog = catalog;
        this.enrichment = enrichment;
        this.feedback = feedback;
        this.minCommonGames = Math.max(1, minCommonGames);
        this.hybridK = Math.max(0, hybridK);
        this.minReviews = Math.max(0, minReviews);
    }

    /**
     * Juegos de tu backlog ordenados por lo que más te puede apetecer. El estado de cada juego lo decide
     * {@link io.github.lidtol.steambacklog.recommend.StatusResolver}: el elegido a mano o el deducido por horas y
     * logros (los pasados por logros ya no salen como candidatos).
     *
     * @param preferShort favorecer los juegos a los que les queda poco para acabar
     */
    public List<Scored> backlog(String steamid, double explore, boolean preferShort) {
        return backlog(steamid, explore, preferShort, null);
    }

    /**
     * Como {@link #backlog(String, double, boolean)}, pero solo con lo que cabe en {@code hours} horas de juego
     * (ver {@link BacklogScorer#fits}). Con {@code hours} null no se filtra nada.
     */
    public List<Scored> backlog(String steamid, double explore, boolean preferShort, Double hours) {
        List<OwnedGame> library = libraries.library(steamid);
        Map<Long, Status> status = statuses.statuses(steamid, library);
        List<Long> appids = library.stream().map(OwnedGame::getAppid).toList();
        Map<Long, DurationDto> duration = durations.estimate(appids);
        // Etiquetas y reseñas de toda la biblioteca de una vez: juego a juego eran dos consultas por juego
        Map<Long, List<String>> tags = catalog.tagsOf(appids);
        Map<Long, Reviews> reviews = catalog.reviewsOf(appids);
        List<Item> items = library.stream()
                .map(g -> new Item(
                        g.getAppid(),
                        g.getMinutes(),
                        status.get(g.getAppid()),
                        tags.get(g.getAppid()),
                        reviews.get(g.getAppid()),
                        g.getLastPlayed(),
                        duration.containsKey(g.getAppid()) ? duration.get(g.getAppid()).hours() : null))
                .toList();
        List<DuelResult> results = duels.findBySteamid(steamid).stream()
                .map(d -> new DuelResult(d.getWinner(), d.getLoser()))
                .toList();
        List<Scored> scored = BacklogScorer.score(items, results, explore, preferShort, feedback.opinions(steamid),
                Instant.now(), new Random());
        if (hours == null) return scored;
        Map<Long, Item> byId = items.stream().collect(Collectors.toMap(Item::appid, Function.identity(), (a, b) -> a));
        return scored.stream().filter(s -> BacklogScorer.fits(byId.get(s.appid()), hours)).toList();
    }

    /**
     * Juegos de tu backlog (sin tocar, pendientes o en curso) que más se parecen por etiquetas a uno de tu biblioteca.
     * El juego del que se parte puede estar en cualquier estado: lo normal es partir de uno que ya te has pasado.
     *
     * @throws NotFoundException si el juego no está en tu biblioteca
     */
    public List<LikeThis.Match> likeThis(String steamid, long appid) {
        List<OwnedGame> library = libraries.library(steamid);
        if (library.stream().noneMatch(g -> g.getAppid() == appid)) {
            throw new NotFoundException("Ese juego no está en tu biblioteca.");
        }
        Map<Long, Status> status = statuses.statuses(steamid, library);
        Set<Long> candidates = library.stream()
                .map(OwnedGame::getAppid)
                .filter(id -> BacklogScorer.CANDIDATE.contains(status.get(id)))
                .collect(Collectors.toSet());
        Map<Long, List<String>> tags = catalog.tagsOf(library.stream().map(OwnedGame::getAppid).toList());
        return LikeThis.to(appid, tags, candidates, LIKE_THIS_LIMIT);
    }

    /**
     * Juegos que no tienes, juntando dos recomendadores con {@link HybridScorer}:
     * <ul>
     *   <li>Colaborativo: los que han jugado (muchas horas) los perfiles más parecidos al tuyo. Solo se cargan las
     *       bibliotecas de los perfiles que comparten contigo al menos {@code minCommonGames} juegos jugados; el IDF,
     *       en cambio, se cuenta sobre todos los perfiles guardados.</li>
     *   <li>Por contenido: juegos del catálogo con al menos {@code minReviews} reseñas cuyas etiquetas encajan con tu
     *       perfil. Es lo que sale cuando no hay perfiles parecidos.</li>
     * </ul>
     */
    public HybridScorer.Result similar(String steamid) {
        List<OwnedGame> library = libraries.library(steamid);
        Map<Long, Status> status = statuses.statuses(steamid, library);
        Set<Long> abandoned = status.entrySet().stream()
                .filter(e -> e.getValue() == Status.ABANDONADO)
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        List<Played> mine = library.stream().map(g -> played(g, null)).toList();
        List<Long> liked = library.stream()
                .filter(g -> g.getMinutes() > 0 && !abandoned.contains(g.getAppid()))
                .map(OwnedGame::getAppid)
                .toList();
        Map<String, List<OwnedGame>> neighbors = libraries.neighbors(steamid, liked, minCommonGames);

        // Estados que los vecinos que usan la app han elegido a mano: los abandonos no cuentan como positivos
        Map<String, Map<Long, Status>> marked = new HashMap<>();
        if (!neighbors.isEmpty()) {
            gameStatuses.findBySteamidIn(neighbors.keySet()).forEach(st ->
                    marked.computeIfAbsent(st.getSteamid(), k -> new HashMap<>()).put(st.getAppid(), st.getStatus()));
        }
        Map<String, List<Played>> others = new HashMap<>();
        Set<Long> candidates = new HashSet<>();
        neighbors.forEach((id, games) -> {
            Map<Long, Status> theirs = marked.getOrDefault(id, Map.of());
            others.put(id, games.stream().map(g -> played(g, theirs.get(g.getAppid()))).toList());
            games.forEach(g -> candidates.add(g.getAppid()));
        });

        Set<Long> all = new HashSet<>(candidates);
        library.forEach(g -> all.add(g.getAppid()));
        Map<Long, Integer> owners = new HashMap<>();
        if (!all.isEmpty()) owned.owners(all).forEach(c -> owners.put(c.appid(), (int) c.profiles()));
        Popularity popularity = new Popularity((int) owned.profilesWithGames(), id -> owners.getOrDefault(id, 0));

        Map<Long, Integer> opinions = feedback.opinions(steamid);
        Set<Long> notGames = catalog.notGames(candidates);
        Set<Long> withTags = new HashSet<>(candidates);
        library.forEach(g -> withTags.add(g.getAppid()));
        Map<Long, List<String>> tags = new HashMap<>(catalog.tagsOf(withTags));
        Function<Long, List<String>> tagsOf = id -> tags.getOrDefault(id, List.of());
        // lo que no te interesa no se recomienda, venga de donde venga
        SimilarScorer.Result collab = SimilarScorer.recommend(mine, abandoned, others, popularity,
                id -> !notGames.contains(id) && opinions.getOrDefault(id, 0) >= 0, tagsOf,
                SIMILAR_LIMIT * HybridScorer.POOL);

        // Por contenido: candidatos que comparten alguna etiqueta con lo que has jugado (y no abandonado)
        Set<String> myTags = new HashSet<>();
        liked.forEach(id -> myTags.addAll(tagsOf.apply(id)));
        List<AppName> fromCatalog = catalog.contentCandidates(steamid, myTags, minReviews, CONTENT_CANDIDATES);
        Set<Long> moreTags = new HashSet<>(opinions.keySet());
        fromCatalog.forEach(g -> moreTags.add(g.appid()));
        tags.putAll(catalog.tagsOf(moreTags));
        List<Candidate> catalogGames = fromCatalog.stream()
                .map(g -> new Candidate(g.appid(), g.name(), tagsOf.apply(g.appid())))
                .toList();
        List<TasteProfile.Game> games = library.stream()
                .map(g -> new TasteProfile.Game(g.getAppid(), g.getMinutes(), status.get(g.getAppid()), g.getLastPlayed()))
                .toList();
        List<ContentScorer.Match> content = ContentScorer.recommend(games, tagsOf, catalogGames, opinions, Instant.now(),
                SIMILAR_LIMIT * HybridScorer.POOL);

        List<Played> likedGames = mine.stream().filter(p -> p.minutes() > 0 && !abandoned.contains(p.appid())).toList();
        HybridScorer.Result result = HybridScorer.mix(collab, content, likedGames, tagsOf, hybridK, SIMILAR_LIMIT);
        // Los recomendados sin etiquetas (de bibliotecas de amigos, que no se enriquecen) a la cola: la próxima vez
        // tendrán su «Porque se parece a...» y se sabrá si son un juego
        Map<Long, String> unknown = new HashMap<>();
        result.games().stream().filter(g -> !tags.containsKey(g.appid())).forEach(g -> unknown.put(g.appid(), g.name()));
        enrichment.enqueueSuggested(unknown);
        return result;
    }

    /**
     * Tu biblioteca comparada con la de otro perfil público (se descarga si aún no está guardada): compatibilidad,
     * juegos en común y juegos suyos que te encajarían (ver {@link Compare}). Los suyos de los que no se conocen las
     * etiquetas se ponen en la cola de la tienda, como los del colaborativo.
     *
     * @throws InvalidDataException si es tu propio perfil
     */
    public Compare.Result compare(String steamid, String other) {
        if (steamid.equals(other)) throw new InvalidDataException("Elige otro perfil: ese eres tú.");
        List<OwnedGame> library = libraries.library(steamid);
        List<OwnedGame> theirs = libraries.library(other);
        Map<Long, Status> mine = statuses.statuses(steamid, library);
        Map<Long, Status> theirStatus = statuses.statuses(other, theirs);

        Set<Long> all = new HashSet<>();
        library.forEach(g -> all.add(g.getAppid()));
        theirs.forEach(g -> all.add(g.getAppid()));
        Map<Long, Integer> owners = new HashMap<>();
        owned.owners(all).forEach(c -> owners.put(c.appid(), (int) c.profiles()));
        Popularity popularity = new Popularity((int) owned.profilesWithGames(), id -> owners.getOrDefault(id, 0));
        Set<Long> notGames = catalog.notGames(theirs.stream().map(OwnedGame::getAppid).collect(Collectors.toSet()));
        Map<Long, List<String>> tags = catalog.tagsOf(all);
        Function<Long, List<String>> tagsOf = id -> tags.getOrDefault(id, List.of());

        Compare.Result result = Compare.of(
                library.stream().map(g -> played(g, mine.get(g.getAppid()))).toList(),
                theirs.stream().map(g -> played(g, theirStatus.get(g.getAppid()))).toList(),
                popularity, id -> !notGames.contains(id), tagsOf,
                library.stream()
                        .map(g -> new TasteProfile.Game(g.getAppid(), g.getMinutes(), mine.get(g.getAppid()), g.getLastPlayed()))
                        .toList(),
                Instant.now());
        Map<Long, String> unknown = new HashMap<>();
        result.forYou().stream().filter(p -> tagsOf.apply(p.appid()).isEmpty()).forEach(p -> unknown.put(p.appid(), p.name()));
        enrichment.enqueueSuggested(unknown);
        return result;
    }

    private static Played played(OwnedGame g, Status status) {
        return new Played(g.getAppid(), g.getName(), g.getMinutes(), status);
    }
}

package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.StatsResponse;
import io.github.lidtol.steambacklog.dto.StatsResponse.Day;
import io.github.lidtol.steambacklog.dto.StatsResponse.TagHours;
import io.github.lidtol.steambacklog.dto.StatsResponse.TasteTag;
import io.github.lidtol.steambacklog.dto.StatsResponse.Totals;
import io.github.lidtol.steambacklog.dto.StatsResponse.YearCount;
import io.github.lidtol.steambacklog.exception.ConflictException;
import io.github.lidtol.steambacklog.model.LibrarySnapshot;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.recommend.TasteProfile;
import io.github.lidtol.steambacklog.recommend.TfIdf;
import io.github.lidtol.steambacklog.repository.LibrarySnapshotRepository;
import io.github.lidtol.steambacklog.repository.LibraryTotals;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import io.github.lidtol.steambacklog.steam.GameCatalog;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Historial del backlog (una foto al día) y estadísticas de la biblioteca guardada. */
@Service
public class StatsService {

    /** Días de historial que se devuelven. */
    static final int HISTORY_DAYS = 365;
    static final int TOP_TAGS = 10;
    /** Etiquetas que se enseñan del perfil de gustos. */
    static final int TASTE_TAGS = 8;
    /** Etiquetas que tiene casi todo: no dicen nada de tus gustos. */
    static final Set<String> GENERIC_TAGS = Set.of("Singleplayer", "Multiplayer", "Indie", "Casual");

    private final LibrarySnapshotRepository snapshots;
    private final OwnedGameRepository owned;
    private final ProfileRepository profiles;
    private final GameCatalog catalog;
    private final StatusService statuses;
    private final Clock clock;

    @Autowired
    StatsService(LibrarySnapshotRepository snapshots, OwnedGameRepository owned, ProfileRepository profiles,
                 GameCatalog catalog, StatusService statuses) {
        this(snapshots, owned, profiles, catalog, statuses, Clock.systemDefaultZone());
    }

    StatsService(LibrarySnapshotRepository snapshots, OwnedGameRepository owned, ProfileRepository profiles,
                 GameCatalog catalog, StatusService statuses, Clock clock) {
        this.snapshots = snapshots;
        this.owned = owned;
        this.profiles = profiles;
        this.catalog = catalog;
        this.statuses = statuses;
        this.clock = clock;
    }

    /**
     * Guarda la foto de hoy: juegos por estado y horas, todo calculado aquí con la biblioteca guardada. Antes los
     * números los mandaba el frontend, que era quien sabía de logros; ahora el estado lo decide el servidor y la foto
     * no depende de lo que diga el navegador.
     * <p>
     * Sin {@code @Transactional} a propósito, como {@link StateService#saveDuel}: si dos pestañas la guardan a la
     * vez, el insert de la segunda choca con uk_library_snapshot. Dentro de una transacción del método, ese fallo la
     * dejaría marcada como rollback-only y al terminar saltaría un UnexpectedRollbackException (un 500) aunque aquí
     * se capture. Así cada consulta y el save van en su propia transacción y el choque se puede ignorar de verdad.
     */
    public void saveToday(String steamid) {
        List<OwnedGame> library = owned.findBySteamid(steamid);
        if (library.isEmpty()) throw new ConflictException("No hay ninguna biblioteca guardada. Vuelve a cargarla.");
        Map<Status, Integer> counts = new EnumMap<>(Status.class);
        statuses.statuses(steamid, library).values().forEach(s -> counts.merge(s, 1, Integer::sum));
        LibraryTotals totals = owned.totals(steamid);
        profiles.ensure(steamid);
        LocalDate today = LocalDate.now(clock);
        LibrarySnapshot snap = snapshots.findBySteamidAndTakenOn(steamid, today)
                .orElseGet(() -> new LibrarySnapshot(steamid, today));
        snap.update(counts, totals.minutes());
        try {
            snapshots.save(snap);
        } catch (DataIntegrityViolationException e) {
            // otra pestaña guardó la de hoy a la vez: vale cualquiera de las dos
        }
    }

    @Transactional(readOnly = true)
    public StatsResponse stats(String steamid) {
        LibraryTotals t = owned.totals(steamid);
        Totals totals = new Totals(t.games(), t.played(), round1(t.minutes() / 60.0));
        List<Day> history = snapshots
                .findBySteamidAndTakenOnGreaterThanEqualOrderByTakenOn(steamid, LocalDate.now(clock).minusDays(HISTORY_DAYS))
                .stream()
                .map(s -> new Day(s.getTakenOn(), s.counts(), round1(s.getMinutes() / 60.0)))
                .toList();
        List<OwnedGame> library = owned.findBySteamid(steamid);
        return new StatsResponse(totals, history, hoursByTag(library), lastPlayedByYear(library, clock.getZone()),
                taste(steamid, library));
    }

    /**
     * Las {@link #TASTE_TAGS} etiquetas que más pesan en tu perfil de gustos ({@link TasteProfile}), el mismo con el que
     * el recomendador decide qué te encaja: horas, si lo has pasado (×1,5) o abandonado (resta) y hace cuánto lo
     * jugaste. Por eso cambia al marcar juegos como pasados o abandonados. Solo las que suman, relativas a la primera.
     */
    List<TasteTag> taste(String steamid, List<OwnedGame> library) {
        if (library.isEmpty()) return List.of();
        Map<Long, Status> status = statuses.statuses(steamid, library);
        Map<Long, Map<String, Double>> vectors = TfIdf.vectors(catalog.tagsOf(library.stream().map(OwnedGame::getAppid).toList()));
        List<TasteProfile.Game> games = library.stream()
                .map(g -> new TasteProfile.Game(g.getAppid(), g.getMinutes(), status.get(g.getAppid()), g.getLastPlayed()))
                .toList();
        List<Map.Entry<String, Double>> top = TasteProfile.of(games, vectors, clock.instant()).entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(TASTE_TAGS)
                .toList();
        if (top.isEmpty()) return List.of();
        double max = top.getFirst().getValue();
        return top.stream().map(e -> new TasteTag(e.getKey(), Math.round(e.getValue() / max * 100) / 100.0)).toList();
    }

    /** Horas por etiqueta (de los juegos de los que se conocen etiquetas), de más a menos. */
    List<TagHours> hoursByTag(List<OwnedGame> library) {
        List<OwnedGame> played = library.stream().filter(g -> g.getMinutes() > 0).toList();
        // Las etiquetas de todos de una vez: juego a juego era una consulta por cada juego jugado
        Map<Long, List<String>> tagsOf = catalog.tagsOf(played.stream().map(OwnedGame::getAppid).toList());
        Map<String, Long> minutes = new HashMap<>();
        Map<String, Integer> games = new HashMap<>();
        for (OwnedGame g : played) {
            for (String tag : tagsOf.getOrDefault(g.getAppid(), List.of())) {
                if (GENERIC_TAGS.contains(tag)) continue;
                minutes.merge(tag, g.getMinutes(), Long::sum);
                games.merge(tag, 1, Integer::sum);
            }
        }
        return minutes.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(TOP_TAGS)
                .map(e -> new TagHours(e.getKey(), round1(e.getValue() / 60.0), games.get(e.getKey())))
                .toList();
    }

    /** Cuántos juegos jugaste por última vez en cada año (los que nunca se han jugado no cuentan). */
    static List<YearCount> lastPlayedByYear(List<OwnedGame> library, ZoneId zone) {
        Map<Integer, Integer> byYear = new TreeMap<>();
        for (OwnedGame g : library) {
            if (g.getLastPlayed() <= 0) continue;
            byYear.merge(Instant.ofEpochSecond(g.getLastPlayed()).atZone(zone).getYear(), 1, Integer::sum);
        }
        return byYear.entrySet().stream().map(e -> new YearCount(e.getKey(), e.getValue())).toList();
    }

    private static double round1(double x) {
        return Math.round(x * 10) / 10.0;
    }
}

package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.StatsResponse;
import io.github.lidtol.steambacklog.dto.StatsResponse.Day;
import io.github.lidtol.steambacklog.dto.StatsResponse.TagHours;
import io.github.lidtol.steambacklog.dto.StatsResponse.Totals;
import io.github.lidtol.steambacklog.dto.StatsResponse.YearCount;
import io.github.lidtol.steambacklog.exception.ApiException;
import io.github.lidtol.steambacklog.model.GameStatus;
import io.github.lidtol.steambacklog.model.LibrarySnapshot;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.repository.LibrarySnapshotRepository;
import io.github.lidtol.steambacklog.repository.LibraryTotals;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import io.github.lidtol.steambacklog.steam.SteamSource;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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
    /** Etiquetas que tiene casi todo: no dicen nada de tus gustos. */
    static final Set<String> GENERIC_TAGS = Set.of("Singleplayer", "Multiplayer", "Indie", "Casual");

    private final LibrarySnapshotRepository snapshots;
    private final OwnedGameRepository owned;
    private final ProfileRepository profiles;
    private final SteamSource steam;
    private final Clock clock;

    @Autowired
    StatsService(LibrarySnapshotRepository snapshots, OwnedGameRepository owned, ProfileRepository profiles,
                 SteamSource steam) {
        this(snapshots, owned, profiles, steam, Clock.systemDefaultZone());
    }

    StatsService(LibrarySnapshotRepository snapshots, OwnedGameRepository owned, ProfileRepository profiles,
                 SteamSource steam, Clock clock) {
        this.snapshots = snapshots;
        this.owned = owned;
        this.profiles = profiles;
        this.steam = steam;
        this.clock = clock;
    }

    /**
     * Guarda la foto de hoy. Los números por estado los manda el frontend, que es quien deduce "pasado" a partir
     * de los logros; las horas se calculan aquí con la biblioteca guardada.
     */
    @Transactional
    public void saveToday(String steamid, Map<String, Integer> counts) {
        if (counts == null || counts.isEmpty()) throw new ApiException(400, "Faltan los juegos por estado.");
        LibraryTotals totals = owned.totals(steamid);
        long sum = 0;
        for (var e : counts.entrySet()) {
            if (!GameStatus.VALUES.contains(e.getKey())) throw new ApiException(400, "Estado no válido: " + e.getKey());
            if (e.getValue() == null || e.getValue() < 0) throw new ApiException(400, "Número de juegos no válido.");
            sum += e.getValue();
        }
        if (sum > totals.games()) {
            throw new ApiException(409, "Hay más juegos en la foto (" + sum + ") que en tu biblioteca guardada ("
                    + totals.games() + "). Vuelve a cargarla.");
        }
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
        return new StatsResponse(totals, history, hoursByTag(library), lastPlayedByYear(library, clock.getZone()));
    }

    /** Horas por etiqueta (de los juegos de los que se conocen etiquetas), de más a menos. */
    List<TagHours> hoursByTag(List<OwnedGame> library) {
        Map<String, Long> minutes = new HashMap<>();
        Map<String, Integer> games = new HashMap<>();
        for (OwnedGame g : library) {
            if (g.getMinutes() <= 0) continue;
            for (String tag : steam.knownTags(String.valueOf(g.getAppid())).orElse(List.of())) {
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

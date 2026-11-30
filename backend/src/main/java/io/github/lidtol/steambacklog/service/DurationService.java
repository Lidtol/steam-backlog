package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.DurationDto;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.repository.AppMinutes;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import org.springframework.stereotype.Service;

/**
 * ¿Cuánto se tarda en pasar un juego? Steam no lo dice y las webs que lo saben (HowLongToBeat) no tienen API
 * pública, así que se estima con lo que hay en la base de datos de todos los perfiles cargados:
 * <ol>
 *   <li>Si al menos {@value #MIN_FINISHED} perfiles lo han marcado como <em>pasado</em>, la mediana de sus horas.
 *       Es la estimación buena.</li>
 *   <li>Si no, y al menos {@value #MIN_PLAYERS} perfiles le han echado más de una hora, la mediana de sus horas.
 *       Es solo una aproximación: mezcla a quien lo acabó con quien lo dejó o lo sigue jugando.</li>
 * </ol>
 * Se usa la mediana y no la media para que una persona con 2000 h no dispare la estimación.
 */
@Service
public class DurationService {

    static final int MIN_FINISHED = 2;
    static final int MIN_PLAYERS = 3;
    /** Los IN (...) muy largos se parten en trozos. */
    private static final int CHUNK = 1000;

    private final OwnedGameRepository owned;

    DurationService(OwnedGameRepository owned) {
        this.owned = owned;
    }

    /** Estimación para los juegos de la biblioteca guardada de un perfil. */
    public Map<Long, DurationDto> forLibrary(String steamid) {
        return estimate(owned.findBySteamid(steamid).stream().map(OwnedGame::getAppid).toList());
    }

    /** Estimación para cada appid del que haya datos suficientes (los demás no aparecen). */
    public Map<Long, DurationDto> estimate(Collection<Long> appids) {
        Map<Long, List<Long>> finished = group(appids, (chunk, x) -> owned.finishedMinutes(chunk, Status.PASADO));
        Map<Long, List<Long>> played = group(appids, owned::playedMinutes);
        Map<Long, DurationDto> out = new HashMap<>();
        for (long appid : appids) {
            List<Long> f = finished.getOrDefault(appid, List.of());
            List<Long> p = played.getOrDefault(appid, List.of());
            if (f.size() >= MIN_FINISHED) out.put(appid, new DurationDto(hours(median(f)), f.size(), "pasados"));
            else if (p.size() >= MIN_PLAYERS) out.put(appid, new DurationDto(hours(median(p)), p.size(), "jugadores"));
        }
        return out;
    }

    private static Map<Long, List<Long>> group(Collection<Long> appids, BiFunction<List<Long>, Long, List<AppMinutes>> query) {
        List<Long> ids = List.copyOf(appids);
        Map<Long, List<Long>> out = new HashMap<>();
        for (int i = 0; i < ids.size(); i += CHUNK) {
            for (AppMinutes row : query.apply(ids.subList(i, Math.min(ids.size(), i + CHUNK)), 60L)) {
                out.computeIfAbsent(row.appid(), k -> new ArrayList<>()).add(row.minutes());
            }
        }
        return out;
    }

    static double median(List<Long> values) {
        List<Long> sorted = values.stream().sorted().toList();
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    /** Minutos → horas, redondeado a la media hora (no tiene sentido más precisión). */
    private static double hours(double minutes) {
        return Math.max(0.5, Math.round(minutes / 30.0) / 2.0);
    }
}

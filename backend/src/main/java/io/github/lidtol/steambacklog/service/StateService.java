package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.StateDto;
import io.github.lidtol.steambacklog.exception.ApiException;
import io.github.lidtol.steambacklog.model.AchievementProgress;
import io.github.lidtol.steambacklog.model.Duel;
import io.github.lidtol.steambacklog.model.EndlessDismissed;
import io.github.lidtol.steambacklog.model.GameStatus;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.repository.DuelRepository;
import io.github.lidtol.steambacklog.repository.EndlessDismissedRepository;
import io.github.lidtol.steambacklog.repository.GameStatusRepository;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Estados elegidos a mano y respuestas a los duelos de un usuario. Antes de guardar nada se asegura de que exista
 * su perfil, porque estados y duelos le pertenecen (clave foránea).
 */
@Service
public class StateService {

    private final GameStatusRepository statuses;
    private final DuelRepository duels;
    private final ProfileRepository profiles;
    private final EndlessDismissedRepository dismissed;
    private final OwnedGameRepository owned;

    StateService(GameStatusRepository statuses, DuelRepository duels, ProfileRepository profiles,
                 EndlessDismissedRepository dismissed, OwnedGameRepository owned) {
        this.statuses = statuses;
        this.duels = duels;
        this.profiles = profiles;
        this.dismissed = dismissed;
        this.owned = owned;
    }

    @Transactional(readOnly = true)
    public StateDto state(String steamid) {
        Map<Long, String> status = new HashMap<>();
        statuses.findBySteamid(steamid).forEach(s -> status.put(s.getAppid(), s.getStatus()));
        Map<String, Long> duelMap = new HashMap<>();
        duels.findBySteamid(steamid).forEach(d -> duelMap.put(d.key(), d.getWinner()));
        List<Long> gone = dismissed.findBySteamid(steamid).stream().map(EndlessDismissed::getAppid).sorted().toList();
        return new StateDto(status, duelMap, gone);
    }

    /** Estados elegidos a mano (appid → estado). */
    @Transactional(readOnly = true)
    public Map<Long, String> manualStatuses(String steamid) {
        Map<Long, String> out = new HashMap<>();
        statuses.findBySteamid(steamid).forEach(s -> out.put(s.getAppid(), s.getStatus()));
        return out;
    }

    /**
     * Sube lo que el navegador tenga y el servidor no (lo que se guardó en localStorage antes de existir la base de
     * datos, o cambios que no llegaron). Si ya hay algo guardado para ese juego o duelo, gana el servidor.
     * Devuelve el estado completo tras mezclar.
     * <p>
     * Solo se guardan juegos de su biblioteca guardada: los demás se ignoran, igual que los estados que no existen
     * (puede ser un juego que ya no tiene, que sigue en la caché del navegador). Si no hay biblioteca guardada no se
     * puede saber cuáles son suyos, y en vez de ignorarlo todo se responde 409: el frontend conserva lo suyo y vuelve
     * a sincronizar después de descargar la biblioteca.
     */
    @Transactional
    public StateDto merge(String steamid, StateDto local) {
        Set<Long> mine = owned.findBySteamid(steamid).stream().map(OwnedGame::getAppid).collect(Collectors.toSet());
        if (mine.isEmpty()) throw new ApiException(409, "Carga tu biblioteca antes de sincronizar.");
        StateDto current = state(steamid);
        profiles.ensure(steamid);
        if (local.status() != null) {
            local.status().forEach((appid, status) -> {
                if (mine.contains(appid) && !current.status().containsKey(appid) && GameStatus.VALUES.contains(status)) {
                    statuses.save(new GameStatus(steamid, appid, status));
                }
            });
        }
        if (local.dismissed() != null) {
            local.dismissed().stream()
                    .filter(appid -> mine.contains(appid) && !current.dismissed().contains(appid)).distinct()
                    .forEach(appid -> dismissed.save(new EndlessDismissed(steamid, appid)));
        }
        if (local.duels() != null) {
            local.duels().forEach((key, winner) -> {
                if (current.duels().containsKey(key)) return;
                Duel d = parseDuel(steamid, key, winner);
                if (d != null && mine.contains(d.getAppA()) && mine.contains(d.getAppB())) duels.save(d);
            });
        }
        return state(steamid);
    }

    /** Cambia el estado de un juego. Un estado vacío lo borra (vuelve a deducirse por horas y logros). */
    @Transactional
    public String setStatus(String steamid, long appid, String status) {
        String value = status == null ? "" : status;
        var existing = statuses.findBySteamidAndAppid(steamid, appid);
        if (value.isEmpty()) {
            existing.ifPresent(statuses::delete);
        } else {
            if (!GameStatus.VALUES.contains(value)) throw new ApiException(400, "Estado no válido: " + value);
            profiles.ensure(steamid);
            existing.ifPresentOrElse(s -> s.setStatus(value), () -> statuses.save(new GameStatus(steamid, appid, value)));
        }
        return value;
    }

    /**
     * Descarta la sugerencia de "juego sin final" (el usuario dice que sí tiene final). Si ya estaba descartada, no
     * cambia nada.
     */
    @Transactional
    public void dismissEndless(String steamid, long appid) {
        profiles.ensure(steamid);
        if (!dismissed.existsById(new AchievementProgress.Key(steamid, appid))) {
            dismissed.save(new EndlessDismissed(steamid, appid));
        }
    }

    /** Guarda la respuesta a un duelo. Si ya estaba respondido, se actualiza. */
    public void saveDuel(String steamid, long a, long b, long winner) {
        Duel d = parseDuel(steamid, Math.min(a, b) + "|" + Math.max(a, b), winner);
        if (d == null) throw new ApiException(400, "Duelo no válido: el ganador debe ser uno de los dos juegos.");
        profiles.ensure(steamid); // fuera del try: si fallara, no debe confundirse con un duelo repetido
        try {
            duels.findBySteamidAndAppAAndAppB(steamid, d.getAppA(), d.getAppB())
                    .ifPresentOrElse(old -> {
                        old.setWinner(d.getWinner());
                        duels.save(old);
                    }, () -> duels.save(d));
        } catch (DataIntegrityViolationException e) {
            // otra petición lo guardó a la vez: ya está
        }
    }

    /** "a|b" con a &lt; b y ganador a o b; null si no es válido. */
    private static Duel parseDuel(String steamid, String key, Long winner) {
        String[] parts = key.split("\\|");
        if (parts.length != 2 || winner == null) return null;
        try {
            long a = Long.parseLong(parts[0]), b = Long.parseLong(parts[1]);
            if (a >= b || (winner != a && winner != b)) return null;
            return new Duel(steamid, a, b, winner);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

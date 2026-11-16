package io.github.lidtol.steambacklog;

import static io.github.lidtol.steambacklog.ApiController.checkAppId;
import static io.github.lidtol.steambacklog.ApiController.checkSteamId;

import java.util.HashMap;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lo que el usuario decide sobre su biblioteca, guardado en la base de datos: estados elegidos a mano y
 * respuestas a los duelos. Mismo formato que usaba el frontend en localStorage.
 */
@RestController
@RequestMapping("/api")
class StateController {

    /** {@code status}: appid → estado. {@code duels}: "appidMenor|appidMayor" → appid ganador. */
    record State(Map<Long, String> status, Map<String, Long> duels) {}

    record StatusBody(String status) {}

    record DuelBody(long a, long b, long winner) {}

    private final GameStatusRepo statuses;
    private final DuelRepo duels;

    StateController(GameStatusRepo statuses, DuelRepo duels) {
        this.statuses = statuses;
        this.duels = duels;
    }

    @GetMapping("/state")
    @Transactional(readOnly = true)
    State state(@RequestParam(defaultValue = "") String steamid) {
        checkSteamId(steamid);
        Map<Long, String> status = new HashMap<>();
        statuses.findBySteamid(steamid).forEach(s -> status.put(s.appid, s.status));
        Map<String, Long> duelMap = new HashMap<>();
        duels.findBySteamid(steamid).forEach(d -> duelMap.put(d.key(), d.winner));
        return new State(status, duelMap);
    }

    /**
     * Sube lo que el navegador tenga y el servidor no (lo que se guardó en localStorage antes de existir la base de
     * datos, o cambios que no llegaron). Si ya hay algo guardado para ese juego o duelo, gana el servidor.
     * Devuelve el estado completo tras mezclar.
     */
    @PostMapping("/state")
    @Transactional
    State merge(@RequestParam(defaultValue = "") String steamid, @RequestBody State local) {
        checkSteamId(steamid);
        State current = state(steamid);
        if (local.status() != null) {
            local.status().forEach((appid, status) -> {
                if (!current.status().containsKey(appid) && GameStatus.VALUES.contains(status)) {
                    statuses.save(new GameStatus(steamid, appid, status));
                }
            });
        }
        if (local.duels() != null) {
            local.duels().forEach((key, winner) -> {
                if (current.duels().containsKey(key)) return;
                Duel d = parseDuel(steamid, key, winner);
                if (d != null) duels.save(d);
            });
        }
        return state(steamid);
    }

    /** Cambia el estado de un juego. Un estado vacío lo borra (vuelve a deducirse por horas y logros). */
    @PutMapping("/status")
    @Transactional
    StatusBody setStatus(@RequestParam(defaultValue = "") String steamid, @RequestParam(defaultValue = "") String appid,
                         @RequestBody StatusBody body) {
        checkSteamId(steamid);
        long id = Long.parseLong(checkAppId(appid));
        String status = body.status() == null ? "" : body.status();
        var existing = statuses.findBySteamidAndAppid(steamid, id);
        if (status.isEmpty()) {
            existing.ifPresent(statuses::delete);
        } else {
            if (!GameStatus.VALUES.contains(status)) throw new ApiException(400, "Estado no válido: " + status);
            existing.ifPresentOrElse(s -> s.status = status, () -> statuses.save(new GameStatus(steamid, id, status)));
        }
        return new StatusBody(status);
    }

    /** Guarda la respuesta a un duelo. Si ya estaba respondido, se actualiza. */
    @PostMapping("/duels")
    StatusBody saveDuel(@RequestParam(defaultValue = "") String steamid, @RequestBody DuelBody body) {
        checkSteamId(steamid);
        Duel d = parseDuel(steamid, Math.min(body.a(), body.b()) + "|" + Math.max(body.a(), body.b()), body.winner());
        if (d == null) throw new ApiException(400, "Duelo no válido: el ganador debe ser uno de los dos juegos.");
        try {
            duels.findBySteamidAndAppAAndAppB(steamid, d.appA, d.appB)
                    .ifPresentOrElse(old -> {
                        old.winner = d.winner;
                        duels.save(old);
                    }, () -> duels.save(d));
        } catch (DataIntegrityViolationException e) {
            // otra petición lo guardó a la vez: ya está
        }
        return new StatusBody("ok");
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

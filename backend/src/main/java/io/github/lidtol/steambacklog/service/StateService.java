package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.StateDto;
import io.github.lidtol.steambacklog.exception.ConflictException;
import io.github.lidtol.steambacklog.exception.InvalidDataException;
import io.github.lidtol.steambacklog.exception.NotFoundException;
import io.github.lidtol.steambacklog.model.Duel;
import io.github.lidtol.steambacklog.model.EndlessDismissed;
import io.github.lidtol.steambacklog.model.GameStatus;
import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.model.SteamAppKey;
import io.github.lidtol.steambacklog.repository.DuelRepository;
import io.github.lidtol.steambacklog.repository.EndlessDismissedRepository;
import io.github.lidtol.steambacklog.repository.GameStatusRepository;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Estados elegidos a mano y respuestas a los duelos de un usuario. Antes de guardar nada se asegura de que exista
 * su perfil, porque estados y duelos le pertenecen (clave foránea).
 */
@Service
public class StateService {

    private static final String NO_LIBRARY = "Carga tu biblioteca antes de guardar cambios.";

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
        statuses.findBySteamid(steamid).forEach(s -> status.put(s.getAppid(), s.getStatus().value()));
        Map<String, Long> duelMap = new HashMap<>();
        duels.findBySteamid(steamid).forEach(d -> duelMap.put(d.key(), d.getWinner()));
        List<Long> gone = dismissed.findBySteamid(steamid).stream().map(EndlessDismissed::getAppid).sorted().toList();
        return new StateDto(status, duelMap, gone);
    }

    /** Estados elegidos a mano (appid → estado). */
    @Transactional(readOnly = true)
    public Map<Long, Status> manualStatuses(String steamid) {
        Map<Long, Status> out = new HashMap<>();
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
        Set<Long> mine = library(steamid);
        StateDto current = state(steamid);
        profiles.ensure(steamid);
        if (local.status() != null) {
            local.status().forEach((appid, status) -> {
                if (mine.contains(appid) && !current.status().containsKey(appid)) {
                    Status.from(status).ifPresent(s -> statuses.save(new GameStatus(steamid, appid, s)));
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

    /**
     * Cambia el estado de un juego de su biblioteca. Un estado vacío lo borra (vuelve a deducirse por horas y logros);
     * eso se deja hacer con cualquier juego, porque solo quita algo suyo y así puede limpiar uno que ya no tiene.
     */
    @Transactional
    public String setStatus(String steamid, long appid, String status) {
        String value = status == null ? "" : status;
        var existing = statuses.findBySteamidAndAppid(steamid, appid);
        if (value.isEmpty()) {
            existing.ifPresent(statuses::delete);
        } else {
            // ya lo valida @ValidStatus en el controlador; se repite por si el servicio se llama desde otro sitio
            Status chosen = Status.from(value).orElseThrow(() -> new InvalidDataException("Estado no válido: " + value));
            requireOwned(steamid, appid);
            profiles.ensure(steamid);
            existing.ifPresentOrElse(s -> s.setStatus(chosen), () -> statuses.save(new GameStatus(steamid, appid, chosen)));
        }
        return value;
    }

    /**
     * Descarta la sugerencia de "juego sin final" (el usuario dice que sí tiene final). Si ya estaba descartada, no
     * cambia nada.
     */
    @Transactional
    public void dismissEndless(String steamid, long appid) {
        requireOwned(steamid, appid);
        profiles.ensure(steamid);
        if (!dismissed.existsById(new SteamAppKey(steamid, appid))) {
            dismissed.save(new EndlessDismissed(steamid, appid));
        }
    }

    /**
     * Guarda la respuesta a un duelo. Si ya estaba respondido, se actualiza.
     *
     * @return true si el duelo es nuevo, false si ya existía (también si otra petición lo creó a la vez)
     */
    public boolean saveDuel(String steamid, long a, long b, long winner) {
        Duel d = parseDuel(steamid, Math.min(a, b) + "|" + Math.max(a, b), winner);
        if (d == null) throw new InvalidDataException("Duelo no válido: el ganador debe ser uno de los dos juegos.");
        requireOwned(steamid, a, b);
        profiles.ensure(steamid); // fuera del try: si fallara, no debe confundirse con un duelo repetido
        try {
            var old = duels.findBySteamidAndAppAAndAppB(steamid, d.getAppA(), d.getAppB());
            if (old.isPresent()) {
                old.get().setWinner(d.getWinner());
                duels.save(old.get());
                return false;
            }
            duels.save(d);
            return true;
        } catch (DataIntegrityViolationException e) {
            return false; // otra petición lo guardó a la vez: ya está
        }
    }

    /**
     * Olvida todas sus respuestas a duelos: los próximos torneos vuelven a preguntarlo todo y la afinidad deja de
     * tenerlas en cuenta. Se puede siempre, tenga o no biblioteca guardada (sin duelos no borra nada).
     *
     * @return cuántos duelos se han borrado
     */
    @Transactional
    public int resetDuels(String steamid) {
        return duels.deleteAllOf(steamid);
    }

    /**
     * Appids de su biblioteca guardada. Si no hay ninguna no se puede saber qué juegos son suyos: 409, y el frontend
     * conserva el cambio en el navegador hasta que la descargue.
     */
    private Set<Long> library(String steamid) {
        Set<Long> mine = owned.appids(steamid);
        if (mine.isEmpty()) throw new ConflictException(NO_LIBRARY);
        return mine;
    }

    /**
     * La misma regla que al mezclar, pero aquí el cambio lo pide el usuario juego a juego: en vez de ignorarlo en
     * silencio se le dice que no es suyo (404). Sin esto, con una sesión cualquiera se podían guardar estados, duelos y
     * descartes de cualquier appid, sin límite: filas que no corresponden a nada de su biblioteca.
     * <p>
     * Se pregunta solo por esos juegos (en «Repasar mis juegos» esto pasa en cada clic): en el caso normal es una
     * consulta que devuelve una fila, tenga la biblioteca 10 juegos o 1000. Solo si no están todos se mira si hay
     * biblioteca, para responder 409 (no hay ninguna guardada) o 404 (ese juego no es suyo) como al mezclar.
     */
    private void requireOwned(String steamid, long... appids) {
        boolean all = appids.length == 1
                ? owned.existsBySteamidAndAppid(steamid, appids[0])
                : owned.countBySteamidAndAppidIn(steamid, Arrays.stream(appids).boxed().toList()) == appids.length;
        if (all) return;
        if (!owned.existsBySteamid(steamid)) throw new ConflictException(NO_LIBRARY);
        throw new NotFoundException("Ese juego no está en tu biblioteca.");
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

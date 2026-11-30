package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.GameStateDto;
import io.github.lidtol.steambacklog.dto.LibraryStatusDto;
import io.github.lidtol.steambacklog.model.AchievementProgress;
import io.github.lidtol.steambacklog.model.EndlessDismissed;
import io.github.lidtol.steambacklog.model.Game;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.recommend.StatusResolver;
import io.github.lidtol.steambacklog.repository.AchievementProgressRepository;
import io.github.lidtol.steambacklog.repository.EndlessDismissedRepository;
import io.github.lidtol.steambacklog.repository.GameRepository;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reúne de la base de datos lo que necesita {@link StatusResolver} (horas, logros, si el juego tiene final y lo que ha
 * decidido el usuario) para toda una biblioteca, con una consulta por tabla.
 */
@Service
public class StatusService {

    private final OwnedGameRepository owned;
    private final AchievementProgressRepository achievements;
    private final EndlessDismissedRepository dismissed;
    private final GameRepository games;
    private final StateService state;

    StatusService(OwnedGameRepository owned, AchievementProgressRepository achievements,
                  EndlessDismissedRepository dismissed, GameRepository games, StateService state) {
        this.owned = owned;
        this.achievements = achievements;
        this.dismissed = dismissed;
        this.games = games;
        this.state = state;
    }

    /** appid → estado de cada juego de la biblioteca, con el elegido a mano. Lo usan recomendadores y estadísticas. */
    @Transactional(readOnly = true)
    public Map<Long, Status> statuses(String steamid, List<OwnedGame> library) {
        Map<Long, Status> manual = state.manualStatuses(steamid);
        Map<Long, Status> out = new HashMap<>();
        resolve(steamid, library, (g, a, endless, gone) -> out.put(g.getAppid(), StatusResolver.resolve(
                manual.get(g.getAppid()), g.getMinutes(), unlocked(a), total(a), endless, gone)));
        return out;
    }

    /**
     * Para el frontend: el estado deducido de cada juego de la biblioteca guardada, sin el elegido a mano (es privado
     * y, en la tuya, el navegador ya lo tiene), y los logros conocidos. Vale para cualquier biblioteca: son datos
     * públicos de Steam.
     */
    @Transactional(readOnly = true)
    public LibraryStatusDto library(String steamid) {
        Map<Long, GameStateDto> out = new HashMap<>();
        resolve(steamid, owned.findBySteamid(steamid), (g, a, endless, gone) -> out.put(g.getAppid(), new GameStateDto(
                StatusResolver.resolve(null, g.getMinutes(), unlocked(a), total(a), endless, gone),
                unlocked(a), total(a))));
        return new LibraryStatusDto(out, achievements.countBySteamidAndState(steamid, AchievementProgress.PENDING));
    }

    private interface Visitor {
        void visit(OwnedGame g, AchievementProgress achievements, boolean endless, boolean dismissed);
    }

    private void resolve(String steamid, List<OwnedGame> library, Visitor visitor) {
        Map<Long, AchievementProgress> ach = achievements.findBySteamid(steamid).stream()
                .collect(Collectors.toMap(AchievementProgress::getAppid, Function.identity()));
        Set<Long> gone = dismissed.findBySteamid(steamid).stream().map(EndlessDismissed::getAppid)
                .collect(Collectors.toSet());
        // "Sin final" sale del catálogo: la tienda lo conoce y ha dado un motivo (MMO, solo multijugador...)
        Set<Long> endless = games.findAllById(library.stream().map(OwnedGame::getAppid).toList()).stream()
                .filter(g -> Game.STORE_FOUND.equals(g.getStoreState()) && g.getEndlessReason() != null
                        && !g.getEndlessReason().isEmpty())
                .map(Game::getAppid)
                .collect(Collectors.toSet());
        for (OwnedGame g : library) {
            visitor.visit(g, ach.get(g.getAppid()), endless.contains(g.getAppid()), gone.contains(g.getAppid()));
        }
    }

    private static Integer unlocked(AchievementProgress a) {
        return a == null ? null : a.getUnlocked();
    }

    private static Integer total(AchievementProgress a) {
        return a == null ? null : a.getTotal();
    }
}

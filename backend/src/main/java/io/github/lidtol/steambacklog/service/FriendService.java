package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.FriendDto;
import io.github.lidtol.steambacklog.model.Profile;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.ProfileCount;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import io.github.lidtol.steambacklog.steam.SteamSource;
import io.github.lidtol.steambacklog.steam.SteamSource.Player;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Tus amigos de Steam con sus bibliotecas. Las bibliotecas ya las guarda {@link LibraryService} para el colaborativo;
 * aquí solo se cuentan. El nombre y el avatar se piden a Steam cada vez y no se guardan: son datos de terceros que no
 * hacen falta para nada más.
 */
@Service
public class FriendService {

    private final SteamSource steam;
    private final LibraryService libraries;
    private final ProfileRepository profiles;
    private final OwnedGameRepository owned;

    FriendService(SteamSource steam, LibraryService libraries, ProfileRepository profiles, OwnedGameRepository owned) {
        this.steam = steam;
        this.libraries = libraries;
        this.profiles = profiles;
        this.owned = owned;
    }

    /** Primero los que tienen más juegos en común contigo; a igualdad, por nombre. */
    public List<FriendDto> friends(String steamid) {
        List<String> ids = steam.friends(steamid);
        if (ids.isEmpty()) return List.of();
        libraries.refreshFriends(steamid);

        Map<String, Player> players = steam.players(ids).stream()
                .collect(Collectors.toMap(Player::steamid, Function.identity(), (a, b) -> a));
        Map<String, Long> games = counts(owned.gameCounts(ids));
        Map<String, Long> common = counts(owned.commonCounts(steamid, ids));
        // con la biblioteca pedida a Steam alguna vez: si no tiene juegos guardados, es privada o está vacía
        Set<String> downloaded = profiles.findAllById(ids).stream()
                .filter(p -> p.getLibraryAt() != null)
                .map(Profile::getSteamid)
                .collect(Collectors.toSet());

        return ids.stream()
                .map(id -> {
                    Player p = players.get(id);
                    Long count = games.containsKey(id) ? games.get(id) : downloaded.contains(id) ? Long.valueOf(0) : null;
                    return new FriendDto(id, p == null ? "" : p.name(), p == null ? "" : p.avatar(), count,
                            common.getOrDefault(id, 0L));
                })
                .sorted(Comparator.comparingLong(FriendDto::common).reversed()
                        .thenComparing(f -> f.name().toLowerCase()))
                .toList();
    }

    private static Map<String, Long> counts(List<ProfileCount> rows) {
        return rows.stream().collect(Collectors.toMap(ProfileCount::steamid, ProfileCount::count));
    }
}

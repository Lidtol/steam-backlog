package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.GameStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GameStatusRepository extends JpaRepository<GameStatus, Long> {

    List<GameStatus> findBySteamid(String steamid);

    /** Estados elegidos a mano por varios perfiles (los vecinos del colaborativo que usan la app). */
    List<GameStatus> findBySteamidIn(Collection<String> steamids);

    Optional<GameStatus> findBySteamidAndAppid(String steamid, long appid);
}

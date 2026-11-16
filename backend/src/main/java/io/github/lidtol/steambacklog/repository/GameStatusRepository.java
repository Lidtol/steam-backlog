package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.GameStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GameStatusRepository extends JpaRepository<GameStatus, Long> {

    List<GameStatus> findBySteamid(String steamid);

    Optional<GameStatus> findBySteamidAndAppid(String steamid, long appid);
}

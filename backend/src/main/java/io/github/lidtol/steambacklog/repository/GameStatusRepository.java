package io.github.lidtol.steambacklog;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface GameStatusRepo extends JpaRepository<GameStatus, Long> {

    List<GameStatus> findBySteamid(String steamid);

    Optional<GameStatus> findBySteamidAndAppid(String steamid, long appid);
}

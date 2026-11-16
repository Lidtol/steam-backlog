package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.Duel;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DuelRepository extends JpaRepository<Duel, Long> {

    List<Duel> findBySteamid(String steamid);

    Optional<Duel> findBySteamidAndAppAAndAppB(String steamid, long appA, long appB);
}

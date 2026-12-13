package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.GameFeedback;
import io.github.lidtol.steambacklog.model.SteamAppKey;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GameFeedbackRepository extends JpaRepository<GameFeedback, SteamAppKey> {

    List<GameFeedback> findBySteamid(String steamid);
}

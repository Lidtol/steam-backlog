package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.AchievementProgress;
import io.github.lidtol.steambacklog.model.EndlessDismissed;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EndlessDismissedRepository extends JpaRepository<EndlessDismissed, AchievementProgress.Key> {

    List<EndlessDismissed> findBySteamid(String steamid);
}

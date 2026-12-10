package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.EndlessDismissed;
import io.github.lidtol.steambacklog.model.SteamAppKey;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EndlessDismissedRepository extends JpaRepository<EndlessDismissed, SteamAppKey> {

    List<EndlessDismissed> findBySteamid(String steamid);
}

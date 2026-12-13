package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.Challenge;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ChallengeRepository extends JpaRepository<Challenge, Long> {

    List<Challenge> findBySteamidAndMonthOrderById(String steamid, String month);

    Optional<Challenge> findBySteamidAndMonthAndKind(String steamid, String month, String kind);

    @Modifying
    @Query("delete from Challenge c where c.steamid = :steamid and c.month = :month and c.kind = :kind")
    int deleteOne(String steamid, String month, String kind);
}

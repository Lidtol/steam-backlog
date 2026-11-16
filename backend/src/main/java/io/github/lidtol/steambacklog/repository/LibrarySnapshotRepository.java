package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.LibrarySnapshot;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LibrarySnapshotRepository extends JpaRepository<LibrarySnapshot, Long> {

    Optional<LibrarySnapshot> findBySteamidAndTakenOn(String steamid, LocalDate takenOn);

    List<LibrarySnapshot> findBySteamidAndTakenOnGreaterThanEqualOrderByTakenOn(String steamid, LocalDate from);
}

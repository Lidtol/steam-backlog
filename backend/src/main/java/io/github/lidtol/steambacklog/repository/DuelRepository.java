package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.Duel;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface DuelRepository extends JpaRepository<Duel, Long> {

    List<Duel> findBySteamid(String steamid);

    Optional<Duel> findBySteamidAndAppAAndAppB(String steamid, long appA, long appB);

    /** Borrado en bloque de todos sus duelos (el derivado deleteBySteamid los cargaría y borraría uno a uno). */
    @Modifying
    @Query("delete from Duel d where d.steamid = :steamid")
    int deleteAllOf(String steamid);
}

package io.github.lidtol.steambacklog;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface OwnedGameRepo extends JpaRepository<OwnedGame, Long> {

    List<OwnedGame> findBySteamid(String steamid);

    List<OwnedGame> findBySteamidIn(Collection<String> steamids);

    /** Borrado en bloque (el derivado deleteBySteamid cargaría y borraría las filas una a una). */
    @Modifying
    @Query("delete from OwnedGame o where o.steamid = :steamid")
    void deleteAllOf(String steamid);
}

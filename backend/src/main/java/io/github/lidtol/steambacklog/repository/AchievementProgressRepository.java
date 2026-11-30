package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.AchievementProgress;
import io.github.lidtol.steambacklog.model.SteamAppKey;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface AchievementProgressRepository extends JpaRepository<AchievementProgress, SteamAppKey> {

    List<AchievementProgress> findBySteamid(String steamid);

    long countBySteamidAndState(String steamid, String state);

    /**
     * Siguientes logros por consultar, por prioridad y por orden de llegada. Espera a que el juego tenga su ficha de
     * la tienda (que no esté en la cola de game): así se sabe si tiene logros antes de gastar una petición.
     */
    @Query("""
            select a from AchievementProgress a, Game g
            where g.appid = a.appid and a.state = 'pending' and (g.enrichState is null or g.enrichState <> 'pending')
            order by a.priority, a.updatedAt""")
    List<AchievementProgress> nextToCheck(Pageable page);

    /** Saca de la cola todo lo de un perfil (Steam no deja ver sus logros: no tiene sentido seguir preguntando). */
    @Modifying
    @Query("update AchievementProgress a set a.state = 'failed' where a.steamid = :steamid and a.state = 'pending'")
    int failPending(String steamid);
}

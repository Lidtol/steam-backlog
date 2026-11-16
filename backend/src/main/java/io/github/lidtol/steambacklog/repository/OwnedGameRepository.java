package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.OwnedGame;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface OwnedGameRepository extends JpaRepository<OwnedGame, Long> {

    List<OwnedGame> findBySteamid(String steamid);

    List<OwnedGame> findBySteamidIn(Collection<String> steamids);

    /** Borrado en bloque (el derivado deleteBySteamid cargaría y borraría las filas una a una). */
    @Modifying
    @Query("delete from OwnedGame o where o.steamid = :steamid")
    void deleteAllOf(String steamid);

    /** Juegos, juegos con horas y minutos totales de una biblioteca, sumados por la base de datos. */
    @Query("""
            select new io.github.lidtol.steambacklog.repository.LibraryTotals(
                count(o), sum(case when o.minutes > 0 then 1 else 0 end), sum(o.minutes))
            from OwnedGame o where o.steamid = :steamid""")
    LibraryTotals totals(String steamid);

    /** Horas de quienes han marcado el juego como pasado: la mejor pista de cuánto dura. */
    @Query("""
            select new io.github.lidtol.steambacklog.repository.AppMinutes(o.appid, o.minutes)
            from OwnedGame o, GameStatus s
            where s.steamid = o.steamid and s.appid = o.appid and s.status = 'pasado'
              and o.minutes > 0 and o.appid in :appids""")
    List<AppMinutes> finishedMinutes(Collection<Long> appids);

    /** Horas de quien lo ha jugado al menos {@code minMinutes} minutos, para cuando nadie lo ha marcado como pasado. */
    @Query("""
            select new io.github.lidtol.steambacklog.repository.AppMinutes(o.appid, o.minutes)
            from OwnedGame o where o.minutes >= :minMinutes and o.appid in :appids""")
    List<AppMinutes> playedMinutes(Collection<Long> appids, long minMinutes);
}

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

    /** Perfiles con algún juego guardado: la N del IDF del colaborativo. */
    @Query("select count(distinct o.steamid) from OwnedGame o")
    long profilesWithGames();

    /** Cuántos perfiles tienen cada uno de estos juegos (jugados o no): el df del IDF del colaborativo. */
    @Query("""
            select new io.github.lidtol.steambacklog.repository.AppCount(o.appid, count(o))
            from OwnedGame o where o.appid in :appids group by o.appid""")
    List<AppCount> owners(Collection<Long> appids);

    /**
     * Perfiles (sin contar {@code steamid}) que han jugado al menos {@code minCommon} de estos juegos. Es el prefiltro
     * del colaborativo: con menos juegos en común el parecido sale tan bajo que no llegarían a vecinos, así que no
     * hace falta cargar sus bibliotecas. Lo resuelve el índice idx_owned_game_played (V9) sin leer la tabla.
     */
    @Query("""
            select o.steamid from OwnedGame o
            where o.minutes > 0 and o.appid in :appids and o.steamid <> :steamid
            group by o.steamid having count(o) >= :minCommon""")
    List<String> sharingPlayed(String steamid, Collection<Long> appids, long minCommon);

    /** Cuántos juegos guardados tiene cada uno de estos perfiles. Los que no tienen ninguno no salen. */
    @Query("""
            select new io.github.lidtol.steambacklog.repository.ProfileCount(o.steamid, count(o))
            from OwnedGame o where o.steamid in :steamids group by o.steamid""")
    List<ProfileCount> gameCounts(Collection<String> steamids);

    /**
     * Cuántos juegos tiene cada uno de estos perfiles en común con {@code steamid}. Se cruza la tabla consigo misma en
     * vez de pasar los appid de {@code steamid} en un IN: una biblioteca grande tiene miles.
     */
    @Query("""
            select new io.github.lidtol.steambacklog.repository.ProfileCount(o.steamid, count(o))
            from OwnedGame o, OwnedGame m
            where m.steamid = :steamid and m.appid = o.appid and o.steamid in :steamids
            group by o.steamid""")
    List<ProfileCount> commonCounts(String steamid, Collection<String> steamids);
}

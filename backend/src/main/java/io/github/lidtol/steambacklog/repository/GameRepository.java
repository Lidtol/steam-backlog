package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.Game;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface GameRepository extends JpaRepository<Game, Long> {

    /**
     * Nombres de las etiquetas de un juego en el orden de la tienda, en una sola consulta (sin cargar el juego).
     * Lista vacía si el juego no existe o no tiene etiquetas.
     */
    @Query("select t.name from Game g join g.tags t where g.appid = :appid order by index(t)")
    List<String> tagNames(long appid);

    /** Etiquetas de varios juegos a la vez, cada uno en el orden de la tienda (para no hacer una consulta por juego). */
    @Query("""
            select new io.github.lidtol.steambacklog.repository.AppTag(g.appid, t.name)
            from Game g join g.tags t where g.appid in :appids order by g.appid, index(t)""")
    List<AppTag> tagNamesOf(Collection<Long> appids);

    /**
     * De estos, los que la tienda dice que no son un juego (demo, dlc, music, tool...). Los que aún no se han pedido
     * a la tienda (tipo null) no salen: no se sabe y se dan por juegos.
     */
    @Query("select g.appid from Game g where g.appid in :appids and g.appType is not null and g.appType <> 'game'")
    Set<Long> notGames(Collection<Long> appids);

    /**
     * Candidatos del recomendador por contenido para {@code steamid}: juegos (type=game) con al menos
     * {@code minReviews} reseñas, que no tiene y que llevan alguna de estas etiquetas. Primero los que comparten más
     * etiquetas. Es un prefiltro, como el del colaborativo: el parecido de verdad se calcula después, en memoria, pero
     * así no hay que cargar las etiquetas de todo el catálogo.
     */
    @Query("""
            select new io.github.lidtol.steambacklog.repository.AppName(g.appid, g.name)
            from Game g join g.tags t
            where g.appType = 'game' and g.reviewsPositive + g.reviewsNegative >= :minReviews and t.name in :tags
              and g.appid not in (select o.appid from OwnedGame o where o.steamid = :steamid)
            group by g.appid, g.name
            order by count(t) desc, g.appid""")
    List<AppName> contentCandidates(String steamid, Collection<String> tags, long minReviews, Pageable page);

    /** Siguientes juegos de la cola de enriquecimiento que ya se pueden coger, por prioridad. */
    @Query("""
            select g.appid from Game g
            where g.enrichState = 'pending' and (g.enrichNextAt is null or g.enrichNextAt <= :now)
            order by g.enrichPriority, g.appid""")
    List<Long> nextToEnrich(Instant now, Pageable page);

    /**
     * Reserva un juego de la cola hasta {@code until}, solo si sigue libre. Devuelve 1 si lo ha reservado y 0 si otro
     * proceso se ha adelantado: así dos procesos (dos instancias del backend, o dos contextos en los tests) nunca
     * piden a la tienda el mismo juego a la vez.
     */
    @Modifying
    @Query("""
            update Game g set g.enrichNextAt = :until
            where g.appid = :appid and g.enrichState = 'pending' and (g.enrichNextAt is null or g.enrichNextAt <= :now)""")
    int reserve(long appid, Instant now, Instant until);

    /**
     * Juegos de una biblioteca por estado de enriquecimiento. El estado es null para los que nunca se han encolado
     * (o no están en el catálogo).
     */
    @Query("""
            select new io.github.lidtol.steambacklog.repository.StateCount(g.enrichState, count(o))
            from OwnedGame o left join Game g on g.appid = o.appid
            where o.steamid = :steamid group by g.enrichState""")
    List<StateCount> enrichmentOf(String steamid);
}

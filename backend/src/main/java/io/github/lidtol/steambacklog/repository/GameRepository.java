package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.Game;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface GameRepository extends JpaRepository<Game, Long> {

    /**
     * Nombres de las etiquetas de un juego en el orden de la tienda, en una sola consulta (sin cargar el juego).
     * Lista vacía si el juego no existe o no tiene etiquetas.
     */
    @Query("select t.name from Game g join g.tags t where g.appid = :appid order by index(t)")
    List<String> tagNames(long appid);
}

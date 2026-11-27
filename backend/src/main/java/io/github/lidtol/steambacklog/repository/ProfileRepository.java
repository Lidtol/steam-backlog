package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.Profile;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface ProfileRepository extends JpaRepository<Profile, String> {

    /**
     * Da de alta el perfil si aún no existe, para poder guardar datos que dependen de él (las claves foráneas de V5).
     * Se escribe ya (flush) porque los juegos, estados y duelos se insertan nada más guardarlos (id autoincremental)
     * y el perfil tiene que estar antes en la base de datos.
     */
    default void ensure(String steamid) {
        if (!existsById(steamid)) saveAndFlush(new Profile(steamid, null));
    }

    /**
     * Anota cuándo se descargó su biblioteca. Con un UPDATE de esa columna y no guardando un Profile nuevo, que
     * sobrescribiría también last_login_at.
     */
    @Transactional
    @Modifying
    @Query("update Profile p set p.libraryAt = :at where p.steamid = :steamid")
    void markLibrary(String steamid, Instant at);

    @Transactional
    @Modifying
    @Query("update Profile p set p.lastLoginAt = :at where p.steamid = :steamid")
    void markLogin(String steamid, Instant at);

    /** Borra el perfil; sus datos se van con él por las claves foráneas con ON DELETE CASCADE. */
    @Transactional
    @Modifying
    @Query("delete from Profile p where p.steamid = :steamid")
    void deleteBySteamid(String steamid);

    /** Perfiles que nunca han iniciado sesión y cuya biblioteca nadie ha cargado desde {@code before}. */
    @Transactional
    @Modifying
    @Query("delete from Profile p where p.lastLoginAt is null and (p.libraryAt is null or p.libraryAt < :before)")
    int deleteStale(Instant before);
}

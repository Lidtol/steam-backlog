package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.Profile;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public interface ProfileRepository extends JpaRepository<Profile, String> {

    /**
     * Da de alta el perfil si aún no existe, para poder guardar datos que dependen de él (las claves foráneas de V5).
     * <p>
     * Es una sola sentencia para que sea idempotente aunque dos peticiones coincidan: comprobar primero si existe y
     * luego insertar dejaba un hueco en el que las dos lo veían ausente, las dos lo insertaban y una fallaba con la
     * clave primaria duplicada (un 500). Si ya existe, el UPDATE no cambia nada. La sintaxis es la de MySQL; H2 la
     * acepta porque el perfil offline lo arranca con MODE=MySQL. No vale INSERT IGNORE: en MySQL deja la fila
     * bloqueada en modo compartido y, con el bloqueo exclusivo que pide después {@link #lock}, dos peticiones
     * podrían quedarse esperándose la una a la otra.
     */
    @Transactional
    @Modifying
    @Query(value = "insert into profile (steamid) values (:steamid) on duplicate key update steamid = steamid",
            nativeQuery = true)
    void ensure(String steamid);

    /**
     * Bloquea la fila del perfil (SELECT ... FOR UPDATE) hasta que acabe la transacción: otra que quiera bloquearla
     * espera su turno. Sirve para que dos descargas del mismo perfil no borren e inserten sus juegos a la vez. Solo
     * tiene sentido dentro de una transacción, por eso la exige.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Profile p where p.steamid = :steamid")
    Optional<Profile> lock(String steamid);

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

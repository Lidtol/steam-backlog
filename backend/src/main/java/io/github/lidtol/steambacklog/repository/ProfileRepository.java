package io.github.lidtol.steambacklog.repository;

import io.github.lidtol.steambacklog.model.Profile;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProfileRepository extends JpaRepository<Profile, String> {

    /**
     * Da de alta el perfil si aún no existe, para poder guardar datos que dependen de él (las claves foráneas de V5).
     * Se escribe ya (flush) porque los juegos, estados y duelos se insertan nada más guardarlos (id autoincremental)
     * y el perfil tiene que estar antes en la base de datos.
     */
    default void ensure(String steamid) {
        if (!existsById(steamid)) saveAndFlush(new Profile(steamid, null));
    }
}

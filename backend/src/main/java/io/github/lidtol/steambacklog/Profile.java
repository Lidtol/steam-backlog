package io.github.lidtol.steambacklog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/** Un perfil de Steam del que se ha descargado la biblioteca (el usuario o alguien con quien compararlo). */
@Entity
class Profile {

    @Id
    @Column(length = 17)
    String steamid;

    /** Cuándo se descargó su biblioteca de Steam por última vez. Si era privada, se guarda igual (sin juegos). */
    Instant libraryAt;

    protected Profile() {}

    Profile(String steamid, Instant libraryAt) {
        this.steamid = steamid;
        this.libraryAt = libraryAt;
    }
}

package io.github.lidtol.steambacklog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/** Un perfil de Steam del que se ha descargado la biblioteca (el usuario o alguien con quien compararlo). */
@Entity
public class Profile {

    @Id
    @Column(length = 17)
    private String steamid;

    /**
     * Cuándo se pidió su biblioteca a Steam por última vez. Si Steam no dio juegos (privada), se anota igual y se
     * conservan los que ya hubiera guardados.
     */
    private Instant libraryAt;

    /** Último inicio de sesión con Steam; null si es un perfil de otro (un amigo o un perfil consultado). */
    private Instant lastLoginAt;

    protected Profile() {}

    public Profile(String steamid, Instant libraryAt) {
        this.steamid = steamid;
        this.libraryAt = libraryAt;
    }

    public String getSteamid() {
        return steamid;
    }

    public Instant getLibraryAt() {
        return libraryAt;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }
}

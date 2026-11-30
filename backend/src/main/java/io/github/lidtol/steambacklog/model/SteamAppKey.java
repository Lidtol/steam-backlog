package io.github.lidtol.steambacklog.model;

import java.io.Serializable;
import java.util.Objects;

/**
 * Clave primaria compuesta (steamid, appid) de las tablas que guardan algo de un usuario sobre un juego: los logros
 * ({@link AchievementProgress}) y los descartes de «sin final» ({@link EndlessDismissed}). Va en su propia clase para
 * que una entidad no dependa de la otra solo por compartir la forma de la clave.
 * <p>
 * JPA la usa como {@code @IdClass}: los campos tienen que llamarse igual que los {@code @Id} de la entidad, y necesita
 * {@code equals}/{@code hashCode} para comparar claves y {@link Serializable}.
 */
public class SteamAppKey implements Serializable {

    private String steamid;
    private long appid;

    protected SteamAppKey() {}

    public SteamAppKey(String steamid, long appid) {
        this.steamid = steamid;
        this.appid = appid;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SteamAppKey k && k.appid == appid && Objects.equals(k.steamid, steamid);
    }

    @Override
    public int hashCode() {
        return Objects.hash(steamid, appid);
    }
}

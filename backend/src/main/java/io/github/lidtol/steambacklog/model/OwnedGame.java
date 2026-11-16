package io.github.lidtol.steambacklog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Un juego de la biblioteca de un perfil, con los minutos jugados cuando se descargó. */
@Entity
@Table(
        uniqueConstraints = @UniqueConstraint(name = "uk_owned_game", columnNames = {"steamid", "appid"}),
        indexes = @Index(name = "idx_owned_game_appid", columnList = "appid"))
public class OwnedGame {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 17, nullable = false)
    private String steamid;

    private long appid;

    @Column(length = 255)
    private String name;

    private long minutes;

    /** Última partida en segundos desde 1970 ({@code rtime_last_played} de Steam); 0 si nunca o no se sabe. */
    private long lastPlayed;

    protected OwnedGame() {}

    public OwnedGame(String steamid, long appid, String name, long minutes, long lastPlayed) {
        this.steamid = steamid;
        this.appid = appid;
        this.name = name;
        this.minutes = minutes;
        this.lastPlayed = lastPlayed;
    }

    public String getSteamid() {
        return steamid;
    }

    public long getAppid() {
        return appid;
    }

    public String getName() {
        return name;
    }

    public long getMinutes() {
        return minutes;
    }

    public long getLastPlayed() {
        return lastPlayed;
    }
}

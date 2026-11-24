package io.github.lidtol.steambacklog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Un juego de la biblioteca de un perfil, con los minutos jugados cuando se descargó. */
@Entity
@Table(
        uniqueConstraints = @UniqueConstraint(name = "uk_owned_game", columnNames = {"steamid", "appid"}),
        // appid primero: lo usan las consultas por juego (duración, popularidad); con minutes y steamid detrás, el
        // prefiltro del colaborativo se resuelve solo con el índice (V9)
        indexes = @Index(name = "idx_owned_game_played", columnList = "appid, minutes, steamid"))
public class OwnedGame {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 17, nullable = false)
    private String steamid;

    /**
     * Perfil al que pertenece (clave foránea fk_owned_game_profile, migración V5). Comparte la columna steamid y es de solo lectura:
     * se guarda a través de {@link #steamid}, así basta con el SteamID para crear la fila.
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "steamid", insertable = false, updatable = false, foreignKey = @ForeignKey(name = "fk_owned_game_profile"))
    private Profile profile;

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

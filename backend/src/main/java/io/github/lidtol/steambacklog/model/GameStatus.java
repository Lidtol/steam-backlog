package io.github.lidtol.steambacklog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Estado que el usuario ha elegido a mano para un juego (los deducidos no se guardan). */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_game_status", columnNames = {"steamid", "appid"}))
public class GameStatus {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 17, nullable = false)
    private String steamid;

    /**
     * Perfil al que pertenece (clave foránea fk_game_status_profile, migración V5). Comparte la columna steamid y es de solo lectura:
     * se guarda a través de {@link #steamid}, así basta con el SteamID para crear la fila.
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "steamid", insertable = false, updatable = false, foreignKey = @ForeignKey(name = "fk_game_status_profile"))
    private Profile profile;

    private long appid;

    /** Con su texto de siempre en la columna: ver {@link Status}. */
    @Convert(converter = StatusConverter.class)
    @Column(length = 20, nullable = false)
    private Status status;

    protected GameStatus() {}

    public GameStatus(String steamid, long appid, Status status) {
        this.steamid = steamid;
        this.appid = appid;
        this.status = status;
    }

    public String getSteamid() {
        return steamid;
    }

    public long getAppid() {
        return appid;
    }

    public Status getStatus() {
        return status;
    }

    public void setStatus(Status status) {
        this.status = status;
    }
}

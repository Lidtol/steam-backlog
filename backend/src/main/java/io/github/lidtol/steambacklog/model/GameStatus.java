package io.github.lidtol.steambacklog.model;

import jakarta.persistence.Column;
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
import java.util.Set;

/** Estado que el usuario ha elegido a mano para un juego (los deducidos no se guardan). */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_game_status", columnNames = {"steamid", "appid"}))
public class GameStatus {

    public static final Set<String> VALUES = Set.of("sin_tocar", "pendiente", "jugando", "pasado", "abandonado", "sin_final");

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

    @Column(length = 20, nullable = false)
    private String status;

    protected GameStatus() {}

    public GameStatus(String steamid, long appid, String status) {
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

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}

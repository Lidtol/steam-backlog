package io.github.lidtol.steambacklog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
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

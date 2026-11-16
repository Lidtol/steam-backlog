package io.github.lidtol.steambacklog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Respuesta a un duelo "¿cuál te apetece más?". {@code appA} siempre es el appid menor del par.
 * Las columnas se llaman appa/appb porque así las creó Hibernate antes de usar Flyway (ver V1 y V2).
 */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_duel", columnNames = {"steamid", "appa", "appb"}))
public class Duel {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 17, nullable = false)
    private String steamid;

    @Column(name = "appa")
    private long appA;

    @Column(name = "appb")
    private long appB;

    private long winner;

    protected Duel() {}

    public Duel(String steamid, long appA, long appB, long winner) {
        this.steamid = steamid;
        this.appA = appA;
        this.appB = appB;
        this.winner = winner;
    }

    public long getAppA() {
        return appA;
    }

    public long getAppB() {
        return appB;
    }

    public long getWinner() {
        return winner;
    }

    public void setWinner(long winner) {
        this.winner = winner;
    }

    public long getLoser() {
        return winner == appA ? appB : appA;
    }

    /** Clave del par como la usa el frontend: "menor|mayor". */
    public String key() {
        return appA + "|" + appB;
    }
}

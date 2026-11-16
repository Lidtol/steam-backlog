package io.github.lidtol.steambacklog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Respuesta a un duelo "¿cuál te apetece más?". {@code appA} siempre es el appid menor del par. */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(columnNames = {"steamid", "app_a", "app_b"}))
class Duel {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    @Column(length = 17, nullable = false)
    String steamid;

    long appA;
    long appB;
    long winner;

    protected Duel() {}

    Duel(String steamid, long appA, long appB, long winner) {
        this.steamid = steamid;
        this.appA = appA;
        this.appB = appB;
        this.winner = winner;
    }

    /** Clave del par como la usa el frontend: "menor|mayor". */
    String key() {
        return appA + "|" + appB;
    }
}

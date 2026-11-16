package io.github.lidtol.steambacklog;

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
        uniqueConstraints = @UniqueConstraint(columnNames = {"steamid", "appid"}),
        indexes = @Index(columnList = "appid"))
class OwnedGame {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    @Column(length = 17, nullable = false)
    String steamid;

    long appid;

    @Column(length = 255)
    String name;

    long minutes;

    protected OwnedGame() {}

    OwnedGame(String steamid, long appid, String name, long minutes) {
        this.steamid = steamid;
        this.appid = appid;
        this.name = name;
        this.minutes = minutes;
    }
}

package io.github.lidtol.steambacklog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

/**
 * Sugerencia de "juego sin final" que el usuario ha descartado (migración V8). Cambia el estado: con ella, un juego
 * con todos los logros vuelve a contar como pasado aunque el catálogo diga que no tiene final.
 */
@Entity
@IdClass(AchievementProgress.Key.class)
public class EndlessDismissed {

    @Id
    @Column(length = 17)
    private String steamid;

    @Id
    private long appid;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "steamid", insertable = false, updatable = false,
            foreignKey = @ForeignKey(name = "fk_endless_dismissed_profile"))
    private Profile profile;

    protected EndlessDismissed() {}

    public EndlessDismissed(String steamid, long appid) {
        this.steamid = steamid;
        this.appid = appid;
    }

    public long getAppid() {
        return appid;
    }
}

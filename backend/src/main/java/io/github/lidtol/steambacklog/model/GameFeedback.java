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
 * «Me gusta» (1) o «No me interesa» (-1) de un usuario sobre un juego, lo tenga o no (migración V11). Lo usan los dos
 * recomendadores: suma o resta el juego a tu perfil de gustos, y lo que no te interesa deja de recomendarse.
 */
@Entity
@IdClass(SteamAppKey.class)
public class GameFeedback {

    public static final int LIKE = 1;
    public static final int DISLIKE = -1;

    @Id
    @Column(length = 17)
    private String steamid;

    @Id
    private long appid;

    @Column(nullable = false)
    private int opinion;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "steamid", insertable = false, updatable = false,
            foreignKey = @ForeignKey(name = "fk_game_feedback_profile"))
    private Profile profile;

    protected GameFeedback() {}

    public GameFeedback(String steamid, long appid, int opinion) {
        this.steamid = steamid;
        this.appid = appid;
        this.opinion = opinion;
    }

    public long getAppid() {
        return appid;
    }

    public int getOpinion() {
        return opinion;
    }

    public void setOpinion(int opinion) {
        this.opinion = opinion;
    }
}

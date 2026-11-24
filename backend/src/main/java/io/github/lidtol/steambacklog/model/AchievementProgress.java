package io.github.lidtol.steambacklog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * Logros de un usuario en un juego (migración V8). La fila hace también de cola: mientras está {@link #PENDING}, el
 * enriquecimiento en segundo plano tiene que preguntar a Steam.
 */
@Entity
@IdClass(AchievementProgress.Key.class)
public class AchievementProgress {

    public static final String PENDING = "pending";
    public static final String DONE = "done";
    /** Steam no los ha dado (perfil privado, error...): se vuelve a probar cuando juegues más. */
    public static final String FAILED = "failed";

    /** 0: tu biblioteca, que va antes. */
    public static final int PRIORITY_OWN = 0;
    /** 1: la biblioteca de otro perfil que estás mirando (un amigo). */
    public static final int PRIORITY_OTHER = 1;

    /** Clave primaria compuesta (steamid, appid). */
    public static class Key implements Serializable {
        private String steamid;
        private long appid;

        protected Key() {}

        public Key(String steamid, long appid) {
            this.steamid = steamid;
            this.appid = appid;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && k.appid == appid && Objects.equals(k.steamid, steamid);
        }

        @Override
        public int hashCode() {
            return Objects.hash(steamid, appid);
        }
    }

    @Id
    @Column(length = 17)
    private String steamid;

    @Id
    private long appid;

    /** Perfil al que pertenece (fk_achievement_progress_profile). De solo lectura, como en las demás tablas. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "steamid", insertable = false, updatable = false,
            foreignKey = @ForeignKey(name = "fk_achievement_progress_profile"))
    private Profile profile;

    /** Null hasta la primera consulta buena. */
    private Integer unlocked;

    private Integer total;

    /** Minutos jugados cuando se encoló: si cambian, hay que volver a preguntar. */
    private long minutes;

    @Column(length = 10, nullable = false)
    private String state;

    private int priority;

    @Column(nullable = false)
    private Instant updatedAt;

    protected AchievementProgress() {}

    public AchievementProgress(String steamid, long appid) {
        this.steamid = steamid;
        this.appid = appid;
    }

    public String getSteamid() {
        return steamid;
    }

    public long getAppid() {
        return appid;
    }

    public Integer getUnlocked() {
        return unlocked;
    }

    public Integer getTotal() {
        return total;
    }

    public long getMinutes() {
        return minutes;
    }

    public String getState() {
        return state;
    }

    /**
     * Lo pone en la cola si es nuevo o has jugado desde la última consulta. Lo que ya se sabía se conserva mientras
     * tanto: sigue valiendo hasta que llegue lo nuevo.
     */
    public boolean enqueue(long minutes, int priority) {
        boolean changed = state == null || this.minutes != minutes;
        if (changed) {
            this.minutes = minutes;
            this.state = PENDING;
            this.priority = priority;
        } else if (PENDING.equals(state)) {
            this.priority = Math.min(this.priority, priority);
        }
        updatedAt = Instant.now();
        return changed;
    }

    public void done(int unlocked, int total) {
        this.unlocked = unlocked;
        this.total = total;
        this.state = DONE;
        updatedAt = Instant.now();
    }

    public void failed() {
        this.state = FAILED;
        updatedAt = Instant.now();
    }
}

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

/**
 * Un reto personal de un mes (migración V12): de qué tipo es y a cuánto quiere llegar. El progreso no se guarda, se
 * calcula con las fotos diarias. Un reto de cada tipo por mes.
 */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_challenge", columnNames = {"steamid", "challenge_month", "kind"}))
public class Challenge {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 17, nullable = false)
    private String steamid;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "steamid", insertable = false, updatable = false, foreignKey = @ForeignKey(name = "fk_challenge_profile"))
    private Profile profile;

    /** AAAA-MM. */
    @Column(name = "challenge_month", length = 7, nullable = false, columnDefinition = "char(7)")
    private String month;

    /** El valor de {@link ChallengeKind}. */
    @Column(length = 20, nullable = false)
    private String kind;

    @Column(nullable = false)
    private int target;

    protected Challenge() {}

    public Challenge(String steamid, String month, ChallengeKind kind, int target) {
        this.steamid = steamid;
        this.month = month;
        this.kind = kind.value();
        this.target = target;
    }

    public ChallengeKind getKind() {
        return ChallengeKind.of(kind).orElseThrow();
    }

    public int getTarget() {
        return target;
    }

    public void setTarget(int target) {
        this.target = target;
    }
}

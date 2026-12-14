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
import java.time.LocalDate;
import java.util.Map;

/**
 * Foto diaria del backlog de un usuario: cuántos juegos hay en cada estado ese día. Con una fila por día se
 * puede dibujar cómo evoluciona el backlog. Si el mismo día se guarda varias veces, se queda la última.
 */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_library_snapshot", columnNames = {"steamid", "taken_on"}))
public class LibrarySnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 17, nullable = false)
    private String steamid;

    /**
     * Perfil al que pertenece (clave foránea fk_library_snapshot_profile, migración V5). Comparte la columna steamid y es de solo lectura:
     * se guarda a través de {@link #steamid}, así basta con el SteamID para crear la fila.
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "steamid", insertable = false, updatable = false, foreignKey = @ForeignKey(name = "fk_library_snapshot_profile"))
    private Profile profile;

    @Column(nullable = false)
    private LocalDate takenOn;

    private int sinTocar;
    private int pendiente;
    private int jugando;
    private int pasado;
    private int abandonado;
    private int sinFinal;

    /** Minutos jugados en total ese día. */
    private long minutes;

    protected LibrarySnapshot() {}

    public LibrarySnapshot(String steamid, LocalDate takenOn) {
        this.steamid = steamid;
        this.takenOn = takenOn;
    }

    /** {@code counts}: estado → número de juegos (los estados que falten cuentan 0). */
    public void update(Map<Status, Integer> counts, long minutes) {
        sinTocar = counts.getOrDefault(Status.SIN_TOCAR, 0);
        pendiente = counts.getOrDefault(Status.PENDIENTE, 0);
        jugando = counts.getOrDefault(Status.JUGANDO, 0);
        pasado = counts.getOrDefault(Status.PASADO, 0);
        abandonado = counts.getOrDefault(Status.ABANDONADO, 0);
        sinFinal = counts.getOrDefault(Status.SIN_FINAL, 0);
        this.minutes = minutes;
    }

    /** Estado (con su texto, para el JSON) → número de juegos. */
    public Map<String, Integer> counts() {
        return Map.of(
                Status.SIN_TOCAR.value(), sinTocar,
                Status.PENDIENTE.value(), pendiente,
                Status.JUGANDO.value(), jugando,
                Status.PASADO.value(), pasado,
                Status.ABANDONADO.value(), abandonado,
                Status.SIN_FINAL.value(), sinFinal);
    }

    public int getPasado() {
        return pasado;
    }

    /** Lo que queda por jugar: sin tocar, pendientes y en curso. */
    public int backlog() {
        return sinTocar + pendiente + jugando;
    }

    public LocalDate getTakenOn() {
        return takenOn;
    }

    public long getMinutes() {
        return minutes;
    }
}

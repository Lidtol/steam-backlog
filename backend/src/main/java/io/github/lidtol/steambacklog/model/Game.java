package io.github.lidtol.steambacklog.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OrderColumn;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Un juego del catálogo de Steam con lo que se sabe de la tienda (migración V6). Es independiente de las bibliotecas:
 * se guarda una vez aunque lo tengan muchos perfiles, y puede existir sin que nadie lo tenga.
 */
@Entity
public class Game {

    /** La tienda conoce el juego. */
    public static final String STORE_FOUND = "found";
    /** La tienda respondió que no lo conoce (retirado, de prueba...). */
    public static final String STORE_MISSING = "missing";

    @Id
    private Long appid;

    @Column(length = 255)
    private String name;

    @Column(length = 512)
    private String headerImage;

    /** Tipo según la tienda: game, dlc, demo... */
    @Column(length = 20)
    private String appType;

    /** {@link #STORE_FOUND}, {@link #STORE_MISSING} o null si aún no se ha preguntado a la tienda. */
    @Column(length = 10)
    private String storeState;

    /** Por qué no tiene final ("MMO", "solo multijugador"), o "" si lo tiene. */
    @Column(length = 40)
    private String endlessReason;

    private Long reviewsPositive;

    private Long reviewsNegative;

    /**
     * Etiquetas de más a menos votada. La posición se guarda en game_tag.sort_order (@OrderColumn), así el orden
     * de la tienda sobrevive a la base de datos.
     */
    @ManyToMany
    @JoinTable(
            name = "game_tag",
            joinColumns = @JoinColumn(name = "appid", foreignKey = @ForeignKey(name = "fk_game_tag_game")),
            inverseJoinColumns = @JoinColumn(name = "tag_id", foreignKey = @ForeignKey(name = "fk_game_tag_tag")))
    @OrderColumn(name = "sort_order")
    private List<Tag> tags = new ArrayList<>();

    @Column(nullable = false)
    private Instant updatedAt;

    protected Game() {}

    public Game(long appid) {
        this.appid = appid;
        this.updatedAt = Instant.now();
    }

    public long getAppid() {
        return appid;
    }

    public String getName() {
        return name;
    }

    public String getHeaderImage() {
        return headerImage;
    }

    public String getAppType() {
        return appType;
    }

    public String getStoreState() {
        return storeState;
    }

    public String getEndlessReason() {
        return endlessReason;
    }

    public Long getReviewsPositive() {
        return reviewsPositive;
    }

    public Long getReviewsNegative() {
        return reviewsNegative;
    }

    public List<Tag> getTags() {
        return tags;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** Datos de la ficha de la tienda. Los null no borran lo que ya hubiera. */
    public void describe(String name, String headerImage, String appType) {
        if (name != null) this.name = name;
        if (headerImage != null) this.headerImage = headerImage;
        if (appType != null) this.appType = appType;
        touch();
    }

    public void setStore(String storeState, String endlessReason) {
        this.storeState = storeState;
        this.endlessReason = endlessReason;
        touch();
    }

    public void setReviews(long positive, long negative) {
        this.reviewsPositive = positive;
        this.reviewsNegative = negative;
        touch();
    }

    private void touch() {
        updatedAt = Instant.now();
    }

    /** Marca el juego como cambiado (al tocar sus etiquetas desde fuera). */
    public void tagsChanged() {
        touch();
    }
}

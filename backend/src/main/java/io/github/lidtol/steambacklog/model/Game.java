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
import org.hibernate.annotations.DynamicUpdate;

/**
 * Un juego del catálogo de Steam con lo que se sabe de la tienda (migración V6). Es independiente de las bibliotecas:
 * se guarda una vez aunque lo tengan muchos perfiles, y puede existir sin que nadie lo tenga.
 */
// Solo se escriben las columnas que cambian: el proceso de enriquecimiento y las peticiones de los usuarios tocan la
// misma fila a la vez (unos la cola, otros las etiquetas) y así no se pisan los cambios de los demás.
@DynamicUpdate
@Entity
public class Game {

    /** La tienda conoce el juego. */
    public static final String STORE_FOUND = "found";
    /** La tienda respondió que no lo conoce (retirado, de prueba...). */
    public static final String STORE_MISSING = "missing";

    /** En la cola de enriquecimiento. */
    public static final String ENRICH_PENDING = "pending";
    /** Ficha, etiquetas y reseñas pedidas a la tienda. */
    public static final String ENRICH_DONE = "done";
    /** Ha fallado demasiadas veces seguidas: se deja de intentar hasta más tarde. */
    public static final String ENRICH_FAILED = "failed";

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

    /** Logros que tiene el juego según la tienda (V8); null si aún no se sabe. */
    private Integer achievementsTotal;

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

    /** Estado en la cola de enriquecimiento (V7): null si nunca se ha encolado, o una de las constantes ENRICH_*. */
    @Column(length = 10)
    private String enrichState;

    /** 0 se procesa antes que 1, y 1 antes que 2 (ver EnrichmentService). */
    private int enrichPriority = 2;

    private int enrichAttempts;

    /** No se coge de la cola antes de esta hora (reintento, 429 de Steam o reserva de quien lo está procesando). */
    private Instant enrichNextAt;

    /** Último error al enriquecerlo, para poder saber por qué ha fallado. */
    @Column(length = 255)
    private String enrichError;

    /** Cuándo se completó por última vez. */
    private Instant enrichedAt;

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

    public Integer getAchievementsTotal() {
        return achievementsTotal;
    }

    public List<Tag> getTags() {
        return tags;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public String getEnrichState() {
        return enrichState;
    }

    public int getEnrichPriority() {
        return enrichPriority;
    }

    public int getEnrichAttempts() {
        return enrichAttempts;
    }

    public Instant getEnrichNextAt() {
        return enrichNextAt;
    }

    public String getEnrichError() {
        return enrichError;
    }

    public Instant getEnrichedAt() {
        return enrichedAt;
    }

    /** Lo pone en la cola (o le sube la prioridad si ya estaba) para que se pida a la tienda en cuanto se pueda. */
    public void enqueue(int priority) {
        if (!ENRICH_PENDING.equals(enrichState)) {
            enrichState = ENRICH_PENDING;
            enrichAttempts = 0;
            enrichNextAt = null;
            enrichPriority = priority;
        } else {
            enrichPriority = Math.min(enrichPriority, priority);
        }
    }

    /** Ya se tiene todo lo de la tienda. */
    public void enriched(Instant now) {
        enrichState = ENRICH_DONE;
        enrichAttempts = 0;
        enrichNextAt = null;
        enrichError = null;
        enrichedAt = now;
    }

    /** Un intento fallido: se reintenta en {@code retryAt} o, si ya van demasiados, se marca como fallido. */
    public void enrichFailed(String error, Instant retryAt, boolean giveUp) {
        enrichAttempts++;
        enrichError = error == null ? null : error.substring(0, Math.min(255, error.length()));
        enrichNextAt = retryAt;
        if (giveUp) enrichState = ENRICH_FAILED;
    }

    /** Se vuelve a intentar más tarde sin contarlo como fallo (Steam ha limitado las peticiones). */
    public void enrichPostponed(Instant retryAt) {
        enrichNextAt = retryAt;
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

    /** Los null no borran lo que ya se supiera. */
    public void setAchievementsTotal(Integer total) {
        if (total != null) achievementsTotal = total;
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

package io.github.lidtol.steambacklog.steam;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.lidtol.steambacklog.model.Game;
import io.github.lidtol.steambacklog.model.Tag;
import io.github.lidtol.steambacklog.repository.AppName;
import io.github.lidtol.steambacklog.repository.AppTag;
import io.github.lidtol.steambacklog.repository.GameRepository;
import io.github.lidtol.steambacklog.repository.TagRepository;
import io.github.lidtol.steambacklog.steam.SteamSource.Reviews;
import io.github.lidtol.steambacklog.steam.SteamSource.StoreInfo;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Lo que se sabe de la tienda de Steam, guardado en la base de datos (tablas game, tag y game_tag de V6). Lo usan
 * las dos implementaciones de {@link SteamSource}: la real guarda aquí lo que lee de la tienda y la falsa guarda
 * aquí lo de su catálogo de mentira. Sustituye a cache.json: sobrevive a los reinicios y lo comparten todas las
 * instancias del servidor.
 */
@Service
public class GameCatalog {

    private final GameRepository games;
    private final TagRepository tags;
    private final TransactionTemplate tx;

    GameCatalog(GameRepository games, TagRepository tags, PlatformTransactionManager transactions) {
        this.games = games;
        this.tags = tags;
        this.tx = new TransactionTemplate(transactions);
    }

    /** Etiquetas guardadas, de más a menos votada. Vacío si nunca se han leído (una lista vacía no se guarda). */
    public Optional<List<String>> tags(long appid) {
        List<String> names = games.tagNames(appid);
        return names.isEmpty() ? Optional.empty() : Optional.of(List.copyOf(names));
    }

    public Optional<Reviews> reviews(long appid) {
        return games.findById(appid).flatMap(GameCatalog::reviews);
    }

    /** Reseñas de varios juegos en una consulta. Los que no las tienen no salen. */
    public Map<Long, Reviews> reviewsOf(Collection<Long> appids) {
        Map<Long, Reviews> out = new HashMap<>();
        if (appids.isEmpty()) return out;
        for (Game g : games.findAllById(appids)) reviews(g).ifPresent(r -> out.put(g.getAppid(), r));
        return out;
    }

    private static Optional<Reviews> reviews(Game g) {
        if (g.getReviewsPositive() == null || g.getReviewsNegative() == null) return Optional.empty();
        return Optional.of(new Reviews(g.getReviewsPositive(), g.getReviewsNegative()));
    }

    /** Vacío si aún no se ha preguntado a la tienda por este juego. */
    public Optional<StoreInfo> storeInfo(long appid) {
        return games.findById(appid).flatMap(GameCatalog::storeInfo);
    }

    private static Optional<StoreInfo> storeInfo(Game g) {
        if (g.getStoreState() == null) return Optional.empty();
        if (g.getStoreState().equals(Game.STORE_MISSING)) return Optional.of(new StoreInfo(false, null, null));
        String reason = g.getEndlessReason() == null ? "" : g.getEndlessReason();
        return Optional.of(new StoreInfo(true, !reason.isEmpty(), reason));
    }

    /** Etiquetas de varios juegos, cada uno de más a menos votada, en una consulta. Los que no tienen no salen. */
    public Map<Long, List<String>> tagsOf(Collection<Long> appids) {
        Map<Long, List<String>> out = new HashMap<>();
        if (appids.isEmpty()) return out;
        for (AppTag t : games.tagNamesOf(appids)) out.computeIfAbsent(t.appid(), k -> new ArrayList<>()).add(t.tag());
        return out;
    }

    /**
     * Juegos del catálogo que se le pueden recomendar por contenido a {@code steamid}: ver
     * {@link GameRepository#contentCandidates}. Como mucho {@code limit}.
     */
    public List<AppName> contentCandidates(String steamid, Collection<String> tags, long minReviews, int limit) {
        if (tags.isEmpty()) return List.of();
        return games.contentCandidates(steamid, tags, minReviews, PageRequest.of(0, limit));
    }

    /** De estos juegos, los que la tienda dice que no son un juego (demos, DLC, bandas sonoras, herramientas...). */
    public Set<Long> notGames(Collection<Long> appids) {
        return appids.isEmpty() ? Set.of() : games.notGames(appids);
    }

    /** Lo que se sabe de un juego: etiquetas (vacía si no se conocen) y si tiene final (null si no se sabe). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Known(List<String> tags, StoreInfo store) {}

    /** Lo que se sabe de varios juegos, en dos consultas (para devolver una biblioteca entera de una vez). */
    public Map<Long, Known> known(Collection<Long> appids) {
        Map<Long, List<String>> tagsOf = new HashMap<>();
        for (AppTag t : games.tagNamesOf(appids)) tagsOf.computeIfAbsent(t.appid(), k -> new ArrayList<>()).add(t.tag());
        Map<Long, Known> out = new HashMap<>();
        for (Game g : games.findAllById(appids)) {
            StoreInfo store = storeInfo(g).orElse(null);
            List<String> tags = tagsOf.getOrDefault(g.getAppid(), List.of());
            if (store != null || !tags.isEmpty()) out.put(g.getAppid(), new Known(List.copyOf(tags), store));
        }
        return out;
    }

    /** Guarda la ficha de la tienda: si tiene final y, si se conocen, nombre, imagen, tipo y número de logros. */
    public void saveStore(long appid, StoreInfo info, String name, String headerImage, String appType,
                          Integer achievements) {
        update(appid, g -> {
            g.describe(name, headerImage, appType);
            g.setAchievementsTotal(achievements);
            if (info.known()) g.setStore(Game.STORE_FOUND, info.reason() == null ? "" : info.reason());
            else g.setStore(Game.STORE_MISSING, null);
        });
    }

    public void saveReviews(long appid, Reviews reviews) {
        update(appid, g -> g.setReviews(reviews.positive(), reviews.negative()));
    }

    /** Sustituye las etiquetas del juego por estas, en este orden. */
    public void saveTags(long appid, List<String> names) {
        // Las etiquetas nuevas se crean antes, cada una en su propia transacción: si otra petición crea la misma a
        // la vez, choca con uk_tag_name y basta con leer la suya, sin estropear la transacción del juego.
        List<Long> ids = names.stream().distinct().map(this::tagId).toList();
        update(appid, g -> {
            if (!g.getTags().isEmpty()) {
                // Primero se borran las de antes: si se reordenaran fila a fila, una etiqueta podría estar dos
                // veces a la vez en el mismo juego y saltaría la clave primaria (appid, tag_id).
                g.getTags().clear();
                games.saveAndFlush(g);
            }
            ids.forEach(id -> g.getTags().add(tags.getReferenceById(id)));
            g.tagsChanged();
        });
    }

    private long tagId(String name) {
        return tags.findByName(name).map(Tag::getId).orElseGet(() -> {
            try {
                return tags.saveAndFlush(new Tag(name)).getId();
            } catch (DataIntegrityViolationException e) {
                return tags.findByName(name).orElseThrow(() -> e).getId();
            }
        });
    }

    /**
     * Carga el juego (o lo crea), aplica el cambio y lo guarda en una transacción. Si otra petición ha creado el
     * mismo juego a la vez, el insert choca con la clave primaria: se repite una vez y ya lo encuentra.
     */
    private void update(long appid, Consumer<Game> change) {
        Runnable once = () -> tx.executeWithoutResult(s -> {
            Game g = games.findById(appid).orElseGet(() -> new Game(appid));
            change.accept(g);
            games.save(g);
        });
        try {
            once.run();
        } catch (DataIntegrityViolationException e) {
            once.run();
        }
    }
}

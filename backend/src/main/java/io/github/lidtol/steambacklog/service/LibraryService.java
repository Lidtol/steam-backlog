package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.exception.PrivateProfileException;
import io.github.lidtol.steambacklog.model.AchievementProgress;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import io.github.lidtol.steambacklog.steam.GameCatalog;
import io.github.lidtol.steambacklog.steam.GameCatalog.Known;
import io.github.lidtol.steambacklog.steam.SteamSource;
import io.github.lidtol.steambacklog.steam.SteamSource.Game;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Bibliotecas de Steam guardadas en la base de datos. Se guarda la de cada perfil que se carga en la app y la de
 * sus amigos, para poder buscar perfiles parecidos sin pedírselo todo a Steam cada vez.
 */
@Service
public class LibraryService {

    /** Pasado este tiempo, la biblioteca de un amigo se vuelve a descargar. */
    static final Duration FRESH = Duration.ofDays(7);
    /** Como mucho se descargan tantos amigos por consulta (cada uno es una petición a Steam). */
    static final int MAX_FRIENDS = 60;
    private static final int PARALLEL = 6;

    private final SteamSource steam;
    private final ProfileRepository profiles;
    private final OwnedGameRepository owned;
    private final TransactionTemplate tx;
    private final EnrichmentService enrichment;
    private final AchievementService achievements;
    private final GameCatalog catalog;

    LibraryService(SteamSource steam, ProfileRepository profiles, OwnedGameRepository owned, TransactionTemplate tx,
                   EnrichmentService enrichment, AchievementService achievements, GameCatalog catalog) {
        this.steam = steam;
        this.profiles = profiles;
        this.owned = owned;
        this.tx = tx;
        this.enrichment = enrichment;
        this.achievements = achievements;
        this.catalog = catalog;
    }

    /**
     * Descarga la biblioteca de Steam y la guarda. Si Steam no da juegos (perfil privado, o un fallo puntual de
     * Steam, que a veces responde vacío), se anota igualmente el intento para no volver a pedirla enseguida, pero
     * se conserva la biblioteca que ya hubiera: no se distingue un caso del otro y no se pueden perder los datos
     * por un fallo de Steam.
     * <p>
     * Al acabar, los juegos que no tienen datos de la tienda (o los tienen antiguos) se ponen en la cola del
     * enriquecimiento en segundo plano, y los jugados, en la de logros.
     *
     * @param own es la biblioteca del usuario con sesión: sus datos de la tienda y sus logros van antes que los de los
     *            perfiles que mira
     */
    public Optional<List<Game>> download(String steamid, boolean own) {
        Optional<List<Game>> games = save(steamid);
        if (games.isPresent()) {
            List<OwnedGame> library = owned.findBySteamid(steamid);
            enrichment.enqueue(library, own);
            achievements.enqueue(steamid, library,
                    own ? AchievementProgress.PRIORITY_OWN : AchievementProgress.PRIORITY_OTHER);
        }
        return games;
    }

    /** Descarga y guarda la biblioteca, sin encolar nada. */
    private Optional<List<Game>> save(String steamid) {
        Optional<List<Game>> games = steam.ownedGames(steamid);
        tx.executeWithoutResult(s -> {
            // primero el perfil: los juegos apuntan a él (clave foránea) y se insertan en cuanto se guardan
            profiles.ensure(steamid);
            // Dos descargas del mismo perfil a la vez (dos pestañas, o un amigo que se refresca mientras alguien lo
            // consulta) se turnan aquí: si no, las dos borrarían y luego insertarían los mismos juegos, y la segunda
            // chocaría con uk_owned_game. Es un bloqueo de la base de datos, así que vale aunque haya varias
            // instancias de la app; la llamada a Steam va antes, fuera de la transacción, y la espera es corta.
            profiles.lock(steamid);
            profiles.markLibrary(steamid, Instant.now());
            games.ifPresent(list -> {
                owned.deleteAllOf(steamid);
                owned.saveAll(list.stream()
                        .map(g -> new OwnedGame(steamid, g.appid(), g.name(), g.minutes(), g.lastPlayed()))
                        .toList());
            });
        });
        return games;
    }

    /**
     * La biblioteca guardada. Si no hay ninguna (nunca se descargó, o era privada), se vuelve a pedir a Steam, por si
     * el usuario la ha hecho pública desde entonces.
     */
    public List<OwnedGame> library(String steamid) {
        List<OwnedGame> games = owned.findBySteamid(steamid);
        if (!games.isEmpty()) return games;
        download(steamid, true).filter(list -> !list.isEmpty())
                .orElseThrow(() -> new PrivateProfileException("Biblioteca vacía o privada. " + SteamSource.PRIVATE));
        return owned.findBySteamid(steamid);
    }

    /**
     * Etiquetas y datos de la tienda de los juegos de la biblioteca guardada (solo los que ya se conocen). No la
     * descarga si falta, a diferencia de {@link #library}: el frontend la pide mientras se completa en segundo plano.
     */
    public Map<Long, Known> catalog(String steamid) {
        return catalog.known(owned.findBySteamid(steamid).stream().map(OwnedGame::getAppid).toList());
    }

    /**
     * Bibliotecas con las que comparar a un usuario: las de los perfiles guardados (sus amigos de Steam, que se
     * descargan si faltan o son antiguas, y cualquier otro que se haya cargado en la app) que han jugado al menos
     * {@code minCommon} de los juegos de {@code played}. El filtro lo hace la base de datos: solo se cargan las
     * bibliotecas que pueden salir como vecinas, no las de todos los perfiles.
     */
    public Map<String, List<OwnedGame>> neighbors(String steamid, Collection<Long> played, int minCommon) {
        refreshFriends(steamid);
        if (played.isEmpty()) return Map.of();
        List<String> ids = owned.sharingPlayed(steamid, played, minCommon);
        Map<String, List<OwnedGame>> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        for (OwnedGame g : owned.findBySteamidIn(ids)) out.computeIfAbsent(g.getSteamid(), k -> new ArrayList<>()).add(g);
        return out;
    }

    /** Descarga en paralelo (con un tope) las bibliotecas de amigos que falten o estén caducadas. */
    private void refreshFriends(String steamid) {
        Instant stale = Instant.now().minus(FRESH);
        List<String> todo = steam.friends(steamid).stream()
                .filter(f -> profiles.findById(f)
                        .map(p -> p.getLibraryAt() == null || p.getLibraryAt().isBefore(stale))
                        .orElse(true))
                .limit(MAX_FRIENDS)
                .toList();
        Semaphore slots = new Semaphore(PARALLEL); // para no saturar la API de Steam
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String friend : todo) {
                pool.submit(() -> {
                    slots.acquireUninterruptibly();
                    try {
                        // Sin enriquecer: con hasta 60 amigos la cola se multiplicaría. De sus juegos solo hacen
                        // falta las etiquetas y el tipo de los que acaban recomendados, y esos los encola
                        // RecommendationService.
                        save(friend);
                    } catch (RuntimeException e) {
                        // un amigo que falla no impide recomendar con el resto
                    } finally {
                        slots.release();
                    }
                });
            }
        }
    }
}

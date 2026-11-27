package io.github.lidtol.steambacklog.steam;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Todo lo que la API necesita de Steam. Hay dos implementaciones:
 * <ul>
 *   <li>{@link RealSteamSource}: la Web API y la tienda de Steam de verdad (necesita STEAM_API_KEY).</li>
 *   <li>{@link FakeSteamSource}: perfil {@code offline}, lee JSON de resources/fake-steam, sin red ni clave.</li>
 * </ul>
 * Los parámetros ya llegan validados desde los controladores.
 */
public interface SteamSource {

    String PRIVATE = "Pon los detalles de juego en público en tu perfil de Steam.";

    /**
     * Juego de una biblioteca. {@code lastPlayed}: cuándo se jugó por última vez, en segundos desde 1970
     * ({@code rtime_last_played} de Steam); 0 si nunca o si Steam no lo sabe.
     */
    record Game(long appid, String name, long minutes, long lastPlayed) {}

    record Achievements(int total, int achieved) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record StoreInfo(boolean known, Boolean endless, String reason) {}

    record Reviews(long positive, long negative) {}

    /** Datos públicos de un perfil. {@code avatar}: URL de la imagen, vacía si no tiene. */
    record Player(String steamid, String name, String avatar) {}

    /** Nombre personalizado (vanity) → SteamID64. Vacío si no existe. */
    Optional<String> resolveVanity(String vanity);

    /** Nombre público del perfil (el que se ve en Steam). Vacío si no se puede saber. */
    Optional<String> personaName(String steamid);

    /** Biblioteca con minutos jugados. Vacío si el perfil es privado o no tiene juegos. */
    Optional<List<Game>> ownedGames(String steamid);

    /** Logros del usuario en un juego. Los juegos sin logros devuelven 0/0. */
    Achievements achievements(String steamid, String appid);

    /** Sugerencia de "juego sin final" (MMO, solo multijugador...). */
    StoreInfo storeInfo(String appid);

    /** Etiquetas de usuario de la tienda, de más a menos votada (como mucho 10). */
    List<String> tags(String appid);

    /** SteamID64 de los amigos. Vacía si la lista de amigos es privada. */
    List<String> friends(String steamid);

    /**
     * Nombre y avatar de varios perfiles a la vez, para la lista de amigos. Los que Steam no conoce no salen. Lanza
     * {@code ApiException} 502 si Steam falla.
     */
    List<Player> players(Collection<String> steamids);

    /**
     * Etiquetas que ya se conocen, sin pedir nada a la tienda: los recomendadores las usan para no gastar
     * el límite de peticiones. Vacío si nunca se han consultado.
     */
    Optional<List<String>> knownTags(String appid);

    /** Reseñas positivas y negativas que ya se conocen (sin pedir nada a la tienda). */
    Optional<Reviews> knownReviews(String appid);

    /**
     * Pide a la tienda la ficha, las etiquetas y las reseñas del juego, aunque ya se conocieran, y las guarda en el
     * catálogo. Lo usa el enriquecimiento en segundo plano. Lanza {@code ApiException} 429 (con retryAfter) si Steam
     * limita las peticiones.
     */
    void enrich(String appid);
}

package io.github.lidtol.steambacklog;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Optional;

/**
 * Todo lo que la API necesita de Steam. Hay dos implementaciones:
 * <ul>
 *   <li>{@link RealSteamSource}: la Web API y la tienda de Steam de verdad (necesita STEAM_API_KEY).</li>
 *   <li>{@link FakeSteamSource}: perfil {@code offline}, lee JSON de resources/fake-steam, sin red ni clave.</li>
 * </ul>
 * Los parámetros ya llegan validados desde {@link ApiController}.
 */
interface SteamSource {

    String PRIVATE = "Pon los detalles de juego en público en tu perfil de Steam.";

    record Game(long appid, String name, long minutes) {}

    record Achievements(int total, int achieved) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record StoreInfo(boolean known, Boolean endless, String reason) {}

    /** Nombre personalizado (vanity) → SteamID64. Vacío si no existe. */
    Optional<String> resolveVanity(String vanity);

    /** Biblioteca con minutos jugados. Vacío si el perfil es privado o no tiene juegos. */
    Optional<List<Game>> ownedGames(String steamid);

    /** Logros del usuario en un juego. Los juegos sin logros devuelven 0/0. */
    Achievements achievements(String steamid, String appid);

    /** Sugerencia de "juego sin final" (MMO, solo multijugador...). */
    StoreInfo storeInfo(String appid);

    /** Etiquetas de usuario de la tienda, de más a menos votada (como mucho 10). */
    List<String> tags(String appid);
}

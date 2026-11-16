package io.github.lidtol.steambacklog.auth;

import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Inicio de sesión con Steam. Steam usa OpenID 2.0: se manda al usuario a la página de Steam, inicia sesión allí y
 * Steam lo devuelve a {@code returnTo} con unos parámetros {@code openid.*} firmados que dicen quién es. Nunca vemos
 * su contraseña. Hay dos implementaciones:
 * <ul>
 *   <li>{@link SteamOpenIdLogin}: Steam de verdad.</li>
 *   <li>{@link OfflineSteamLogin}: perfil {@code offline}, una página propia para elegir una cuenta de prueba.</li>
 * </ul>
 */
public interface SteamLogin {

    String OPENID_NS = "http://specs.openid.net/auth/2.0";
    String ENDPOINT = "https://steamcommunity.com/openid/login";
    /** Steam devuelve la identidad como https://steamcommunity.com/openid/id/&lt;SteamID64&gt;. */
    Pattern CLAIMED_ID = Pattern.compile("^https://steamcommunity\\.com/openid/id/(\\d{17})$");

    /**
     * Adónde mandar al usuario para que inicie sesión.
     *
     * @param realm dirección de esta aplicación (lo que Steam enseña como "vas a iniciar sesión en...")
     * @param returnTo adónde tiene que volver Steam con la respuesta
     */
    URI loginUrl(String realm, String returnTo);

    /**
     * Comprueba la respuesta de Steam y devuelve el SteamID64 del usuario, o vacío si no es válida.
     *
     * @param params todos los parámetros con los que Steam ha vuelto a {@code returnTo}
     * @param returnTo la dirección a la que se le pidió volver, para que no valga una respuesta para otra
     */
    Optional<String> verify(Map<String, String> params, String returnTo);
}

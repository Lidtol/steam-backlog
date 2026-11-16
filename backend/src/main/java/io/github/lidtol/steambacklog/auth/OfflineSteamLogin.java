package io.github.lidtol.steambacklog.auth;

import io.github.lidtol.steambacklog.steam.FakeSteamSource;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Inicio de sesión de mentira para el modo offline: en vez de ir a Steam, se va a {@code /api/auth/offline}, que
 * enseña las cuentas de prueba. Al elegir una se vuelve a la misma dirección y con los mismos parámetros que
 * mandaría Steam, así que el resto del flujo es idéntico.
 */
@Component
@Profile("offline")
public class OfflineSteamLogin implements SteamLogin {

    public static final String PAGE = "/api/auth/offline";

    private final FakeSteamSource steam;

    OfflineSteamLogin(FakeSteamSource steam) {
        this.steam = steam;
    }

    @Override
    public URI loginUrl(String realm, String returnTo) {
        return UriComponentsBuilder.fromUriString(realm + PAGE)
                .queryParam("return_to", "{returnTo}")
                .encode()
                .buildAndExpand(Map.of("returnTo", returnTo))
                .toUri();
    }

    /** Lo que Steam añadiría a {@code returnTo} si el usuario iniciara sesión con la cuenta {@code steamid}. */
    public URI response(String returnTo, String steamid) {
        String claimed = "https://steamcommunity.com/openid/id/" + steamid;
        return UriComponentsBuilder.fromUriString(returnTo)
                .queryParam("openid.ns", OPENID_NS)
                .queryParam("openid.mode", "id_res")
                .queryParam("openid.op_endpoint", ENDPOINT)
                .queryParam("openid.claimed_id", claimed)
                .queryParam("openid.identity", claimed)
                .queryParam("openid.return_to", "{returnTo}")
                .encode()
                .buildAndExpand(Map.of("returnTo", returnTo))
                .toUri();
    }

    @Override
    public Optional<String> verify(Map<String, String> params, String returnTo) {
        if (!"id_res".equals(params.get("openid.mode")) || !returnTo.equals(params.get("openid.return_to"))) {
            return Optional.empty();
        }
        Matcher id = CLAIMED_ID.matcher(params.getOrDefault("openid.claimed_id", ""));
        if (!id.matches() || !steam.accounts().containsKey(id.group(1))) return Optional.empty();
        return Optional.of(id.group(1));
    }
}

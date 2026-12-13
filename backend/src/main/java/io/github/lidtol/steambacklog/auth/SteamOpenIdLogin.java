package io.github.lidtol.steambacklog.auth;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

/** OpenID 2.0 con Steam de verdad. */
@Component
@Profile("!offline")
class SteamOpenIdLogin implements SteamLogin {

    private static final Logger log = LoggerFactory.getLogger(SteamOpenIdLogin.class);
    private static final String IDENTIFIER_SELECT = OPENID_NS + "/identifier_select";
    /** Campos que Steam tiene que haber firmado: si no, alguien podría cambiarlos por el camino. */
    private static final List<String> MUST_BE_SIGNED = List.of("claimed_id", "identity", "return_to", "op_endpoint");

    private final RestClient http;

    SteamOpenIdLogin(RestClient.Builder http) {
        this.http = http.build();
    }

    @Override
    public URI loginUrl(String realm, String returnTo) {
        return UriComponentsBuilder.fromUriString(ENDPOINT)
                .queryParam("openid.ns", OPENID_NS)
                .queryParam("openid.mode", "checkid_setup")
                .queryParam("openid.return_to", "{returnTo}") // como variable para que se codifiquen ? y &
                .queryParam("openid.realm", "{realm}")
                .queryParam("openid.identity", IDENTIFIER_SELECT)
                .queryParam("openid.claimed_id", IDENTIFIER_SELECT)
                .encode()
                .buildAndExpand(Map.of("returnTo", returnTo, "realm", realm))
                .toUri();
    }

    /**
     * Primero se comprueba lo que se puede comprobar aquí (que vuelva a nuestra dirección, desde Steam y con un
     * SteamID bien formado). Después se le pregunta a Steam si la firma es suya ({@code check_authentication}):
     * así no hace falta guardar claves compartidas, y Steam no acepta dos veces la misma respuesta.
     */
    @Override
    public Optional<String> verify(Map<String, String> params, String returnTo) {
        if (!"id_res".equals(params.get("openid.mode"))) return Optional.empty();
        if (!returnTo.equals(params.get("openid.return_to"))) return Optional.empty();
        if (!ENDPOINT.equals(params.get("openid.op_endpoint"))) return Optional.empty();
        List<String> signed = Arrays.asList(params.getOrDefault("openid.signed", "").split(","));
        if (!signed.containsAll(MUST_BE_SIGNED)) return Optional.empty();
        Matcher id = CLAIMED_ID.matcher(params.getOrDefault("openid.claimed_id", ""));
        if (!id.matches()) return Optional.empty();

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        params.forEach((k, v) -> {
            if (k.startsWith("openid.")) form.add(k, v);
        });
        form.set("openid.mode", "check_authentication");
        try {
            String body = http.post().uri(ENDPOINT)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(String.class);
            boolean valid = body != null && body.lines().map(String::trim).anyMatch("is_valid:true"::equals);
            // sin el SteamID: es un identificador personal y para buscar el fallo basta con el X-Correlation-ID
            if (!valid) log.warn("Steam no ha confirmado la firma del inicio de sesión");
            return valid ? Optional.of(id.group(1)) : Optional.empty();
        } catch (RestClientException e) {
            // Steam caído o lento: el usuario ve «no se pudo iniciar sesión», y aquí queda el motivo
            log.warn("No he podido comprobar el inicio de sesión con Steam: {}", e.getMessage());
            return Optional.empty();
        }
    }
}

package io.github.lidtol.steambacklog.steam;

import io.github.lidtol.steambacklog.exception.SteamUnavailableException;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Cliente de la Web API de Steam (api.steampowered.com), que necesita la clave. */
@Component
@Profile("!offline") // en modo offline se usa FakeSteamSource
class SteamApi {

    private static final String API = "https://api.steampowered.com";

    /** Steam respondió con un código de error. {@code body} es el JSON de la respuesta, o null si no lo era. */
    static class SteamError extends RuntimeException {
        final int status;
        final JsonNode body;

        SteamError(int status, JsonNode body) {
            super("Steam respondió " + status);
            this.status = status;
            this.body = body;
        }
    }

    private final String key;
    private final RestClient http;
    private final JsonMapper json;

    SteamApi(@Value("${steam.api-key}") String key, RestClient.Builder http, JsonMapper json) {
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("Falta STEAM_API_KEY. Copia .env.example a .env y rellénala.");
        }
        this.key = key;
        this.http = http.build();
        this.json = json;
    }

    JsonNode get(String path, Map<String, String> params) {
        var uri = UriComponentsBuilder.fromUriString(API + "/" + path + "/")
                .queryParam("key", key)
                .queryParam("format", "json");
        params.forEach(uri::queryParam);
        URI url = uri.encode().build().toUri();
        try {
            return http.get().uri(url).exchange((req, res) -> {
                int status = res.getStatusCode().value();
                JsonNode body = parse(new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8));
                if (status >= 400) throw new SteamError(status, body);
                if (body == null) throw new SteamUnavailableException("Respuesta inesperada de Steam");
                return body;
            });
        } catch (RestClientException e) {
            throw new SteamUnavailableException("No puedo conectar con Steam");
        }
    }

    private JsonNode parse(String text) throws IOException {
        try {
            JsonNode node = json.readTree(text);
            return node == null || node.isMissingNode() ? null : node;
        } catch (JacksonException e) {
            return null;
        }
    }
}

package io.github.lidtol.steambacklog.steam;

import io.github.lidtol.steambacklog.exception.SteamUnavailableException;
import io.github.lidtol.steambacklog.exception.SteamRateLimitedException;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Peticiones a la tienda de Steam (store.steampowered.com) con ritmo controlado.
 * El límite de la tienda ronda las 200 peticiones cada 5 minutos, así que todas pasan por una cola con
 * 1,6 s entre peticiones y, si Steam responde 429, se pausa todo (5 min por defecto) en lugar de insistir.
 * <p>
 * La cola se mantiene ocupada mientras dura cada petición, así que una que no acabara nunca bloquearía todas las
 * demás. Por eso el cliente HTTP tiene límites de tiempo (spring.http.clients.* en application.properties): si la
 * tienda no responde a tiempo, la petición falla con un 502 y la cola sigue.
 */
@Component
@Profile("!offline") // en modo offline se usa FakeSteamSource
class StoreClient {

    record Response(int status, String body) {}

    private static final long GAP_MS = 1600;
    private static final String LIMITED = "Steam ha limitado las peticiones";

    private final RestClient http;
    private final ReentrantLock queue = new ReentrantLock(true); // justa: se atiende en orden de llegada
    private long nextSlot = 0;
    private long blockedUntil = 0;

    StoreClient(RestClient.Builder http) {
        this.http = http.build();
    }

    Response get(String url, Map<String, String> headers) {
        queue.lock();
        try {
            long blocked = blockedUntil - System.currentTimeMillis();
            if (blocked > 0) throw new SteamRateLimitedException(LIMITED, (int) Math.ceilDiv(blocked, 1000));
            long wait = nextSlot - System.currentTimeMillis();
            if (wait > 0) Thread.sleep(wait);
            nextSlot = System.currentTimeMillis() + GAP_MS;

            Response r = http.get().uri(url).headers(h -> headers.forEach(h::add)).exchange((req, res) -> {
                int status = res.getStatusCode().value();
                if (status == 429) {
                    int secs = parseSeconds(res.getHeaders().getFirst("Retry-After"));
                    blockedUntil = System.currentTimeMillis() + secs * 1000L;
                    throw new SteamRateLimitedException(LIMITED, secs);
                }
                return new Response(status, new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8));
            });
            if (r.status() >= 400) throw new SteamUnavailableException("La tienda respondió " + r.status());
            return r;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SteamUnavailableException("Petición cancelada");
        } catch (RestClientException e) {
            throw new SteamUnavailableException("No puedo conectar con la tienda de Steam");
        } finally {
            queue.unlock();
        }
    }

    private static int parseSeconds(String header) {
        try {
            int secs = Integer.parseInt(header.trim());
            return secs > 0 ? secs : 300;
        } catch (RuntimeException e) {
            return 300;
        }
    }
}

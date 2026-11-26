package io.github.lidtol.steambacklog.config;

import io.github.lidtol.steambacklog.config.RateLimitProperties.Limit;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cubo de fichas (token bucket) por IP y grupo de rutas, en memoria.
 *
 * <p>Cada IP empieza con el cubo lleno ({@code capacity} fichas) y cada petición gasta una. El cubo se va rellenando
 * poco a poco, a un ritmo de {@code capacity} fichas por {@code period}: permite una ráfaga corta (cargar un perfil
 * son dos peticiones seguidas) pero no un ritmo sostenido mayor que el límite. Con el cubo vacío, se sabe
 * exactamente cuánto falta para la siguiente ficha, y eso es lo que se le dice al cliente en el 429.
 *
 * <p>Todo vive en memoria porque solo hay una instancia del servidor: al reiniciarlo, los cupos vuelven a empezar,
 * que no es ningún problema.
 */
@Component
public class RateLimiter {

    public enum Group { STEAM, GENERAL }

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final RateLimitProperties limits;
    private final Clock clock;

    @Autowired
    RateLimiter(RateLimitProperties limits) {
        this(limits, Clock.systemUTC());
    }

    RateLimiter(RateLimitProperties limits, Clock clock) {
        this.limits = limits;
        this.clock = clock;
    }

    /** Gasta una ficha. Devuelve 0 si la petición puede pasar o, si no, los segundos que faltan para que pueda. */
    public long tryConsume(Group group, String ip) {
        Limit limit = group == Group.STEAM ? limits.steam() : limits.general();
        return buckets.computeIfAbsent(group + ":" + ip, k -> new Bucket(limit, clock.millis()))
                .tryConsume(clock.millis());
    }

    /**
     * Borra los cubos que ya se han rellenado del todo: uno lleno es igual que uno nuevo, así que no se pierde nada y
     * el mapa no crece sin límite con cada IP que pasa. Si justo a la vez esa IP hace una petición, como mucho se le
     * regala una ficha.
     */
    @Scheduled(fixedRate = 5, timeUnit = TimeUnit.MINUTES)
    void cleanUp() {
        long now = clock.millis();
        buckets.values().removeIf(b -> b.isFull(now));
    }

    int size() {
        return buckets.size();
    }

    private static final class Bucket {
        private final int capacity;
        private final double perMilli; // fichas que se recuperan por milisegundo
        private double tokens;
        private long last;

        Bucket(Limit limit, long now) {
            this.capacity = limit.capacity();
            this.perMilli = (double) limit.capacity() / limit.period().toMillis();
            this.tokens = capacity;
            this.last = now;
        }

        synchronized long tryConsume(long now) {
            refill(now);
            if (tokens >= 1) {
                tokens--;
                return 0;
            }
            long millis = (long) Math.ceil((1 - tokens) / perMilli);
            return Math.max(1, Math.ceilDiv(millis, 1000));
        }

        synchronized boolean isFull(long now) {
            refill(now);
            return tokens >= capacity;
        }

        private void refill(long now) {
            tokens = Math.min(capacity, tokens + (now - last) * perMilli);
            last = now;
        }
    }
}

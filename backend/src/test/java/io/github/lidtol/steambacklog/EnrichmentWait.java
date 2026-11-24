package io.github.lidtol.steambacklog;

import static org.awaitility.Awaitility.await;

import io.github.lidtol.steambacklog.service.EnrichmentService;
import java.time.Duration;

/** Para los tests que necesitan los datos de la tienda: espera a que el proceso en segundo plano los rellene. */
final class EnrichmentWait {

    private EnrichmentWait() {}

    /** Espera (consultando cada poco, sin un tiempo fijo) a que no quede nada pendiente en la biblioteca. */
    static void untilDone(EnrichmentService enrichment, String steamid) {
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(100))
                .until(() -> enrichment.progress(steamid).pending() == 0);
    }
}

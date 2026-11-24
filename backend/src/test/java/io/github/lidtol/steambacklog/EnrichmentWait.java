package io.github.lidtol.steambacklog;

import static org.awaitility.Awaitility.await;

import io.github.lidtol.steambacklog.service.EnrichmentService;
import java.time.Duration;

/** Para los tests que necesitan los datos de la tienda: espera a que el proceso en segundo plano los rellene. */
final class EnrichmentWait {

    private EnrichmentWait() {}

    /** Espera (consultando cada poco, sin un tiempo fijo) a que no quede nada pendiente en la biblioteca: ni datos de la tienda ni logros. */
    static void untilDone(EnrichmentService enrichment, String steamid) {
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(100))
                .until(() -> {
                    var progress = enrichment.progress(steamid);
                    return progress.pending() == 0 && progress.achievements() == 0;
                });
    }
}

package io.github.lidtol.steambacklog.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Límites de peticiones por IP (app.rate-limit.* en application.properties).
 *
 * @param steam   lo que gasta la clave de Steam: buscar perfiles, descargar bibliotecas, logros, etiquetas...
 * @param general el resto de la API, que solo lee o escribe en la base de datos
 */
@ConfigurationProperties("app.rate-limit")
public record RateLimitProperties(Limit steam, Limit general) {

    /** Se pueden hacer {@code capacity} peticiones seguidas, y el cupo se recupera entero cada {@code period}. */
    public record Limit(int capacity, Duration period) {}
}

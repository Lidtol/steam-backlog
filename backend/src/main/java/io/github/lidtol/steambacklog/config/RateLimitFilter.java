package io.github.lidtol.steambacklog.config;

import io.github.lidtol.steambacklog.config.RateLimiter.Group;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Limita cuántas peticiones a la API hace cada IP. Sin esto, cualquiera podría agotar la cuota diaria de la clave de
 * Steam o llenar la cola de la tienda pidiendo bibliotecas sin parar, porque esas rutas no exigen sesión.
 *
 * <p>La IP es la de la conexión ({@code getRemoteAddr()}). No se lee X-Forwarded-For a mano porque cualquiera puede
 * mandar esa cabecera con la IP que quiera y saltarse el límite. Detrás de un proxy lo resuelve Spring con
 * server.forward-headers-strategy, que solo se activa cuando se sabe que hay un proxy delante.
 */
final class RateLimitFilter extends OncePerRequestFilter {

    /**
     * Las rutas que llaman a Steam. /api/games es la más cara: además de la biblioteca, pone en cola los logros y
     * los datos de la tienda de sus juegos. El callback del login también, porque comprueba la firma con Steam, y la
     * lista de amigos, que pide sus nombres y puede descargar hasta 60 bibliotecas.
     */
    private static final Set<String> STEAM = Set.of("/api/resolve", "/api/games", "/api/achievements", "/api/tags",
            "/api/storeinfo", "/api/auth/steam/callback", "/api/friends");

    private final RateLimiter limiter;
    private final JsonMapper json;

    RateLimitFilter(RateLimiter limiter, JsonMapper json) {
        this.limiter = limiter;
        this.json = json;
    }

    /** Solo la API: la web (Angular), Swagger y los estáticos no tienen nada que gastar. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !path(request).startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Group group = STEAM.contains(path(request)) ? Group.STEAM : Group.GENERAL;
        long wait = limiter.tryConsume(group, request.getRemoteAddr());
        if (wait == 0) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(wait));
        SecurityConfig.error(json, response, HttpStatus.TOO_MANY_REQUESTS,
                "Vas muy rápido: espera " + wait + " s y vuelve a intentarlo.", (int) wait);
    }

    private static String path(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }
}

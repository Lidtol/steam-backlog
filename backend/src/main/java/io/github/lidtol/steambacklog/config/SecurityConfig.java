package io.github.lidtol.steambacklog.config;

import io.github.lidtol.steambacklog.dto.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Quién puede hacer qué.
 * <ul>
 *   <li>Lo público de Steam (bibliotecas, logros, etiquetas, duraciones) se puede consultar sin sesión. Son las rutas
 *       de {@link #PUBLIC_API}; el resto de /api exige sesión, también las que se añadan en el futuro.</li>
 *   <li>Guardar estados y duelos, las recomendaciones, las estadísticas y los datos de tu biblioteca exigen haber iniciado sesión con Steam,
 *       y siempre trabajan con el SteamID de la sesión.</li>
 *   <li>La sesión va en una cookie, así que las peticiones que cambian algo (POST, PUT, DELETE) llevan además un
 *       token CSRF: el servidor lo manda en la cookie XSRF-TOKEN y Angular lo devuelve en la cabecera X-XSRF-TOKEN.
 *       Otra web no puede leer esa cookie, así que no puede hacer cambios en tu nombre.</li>
 *   <li>Cada IP tiene un cupo de peticiones a la API, más pequeño en lo que llama a Steam (RateLimitFilter).</li>
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(RateLimitProperties.class)
public class SecurityConfig {

    /**
     * Las únicas rutas de la API que se pueden usar sin sesión: iniciar sesión y consultar lo público de Steam. Cada
     * una se puede comprobar en Steam sin iniciar sesión, así que no enseñan nada que no sea ya público.
     */
    static final String[] PUBLIC_API = {
            "/api/auth/**",
            "/api/resolve", "/api/games", "/api/games/status", "/api/achievements", "/api/storeinfo", "/api/tags",
            "/api/durations",
    };

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JsonMapper json, RateLimiter limiter) throws Exception {
        http
                // lo primero de todo: una petición rechazada no llega a tocar la sesión ni el token CSRF
                .addFilterBefore(new RateLimitFilter(limiter, json), SecurityContextHolderFilter.class)
                .authorizeHttpRequests(auth -> auth
                        // Lo público de la API se nombra uno a uno. Todo lo demás bajo /api exige sesión: un endpoint
                        // nuevo que se olvide añadir aquí queda privado (cerrado por defecto), no abierto a cualquiera.
                        .requestMatchers(PUBLIC_API).permitAll()
                        .requestMatchers("/api/**").authenticated()
                        // fuera de /api: el Angular, sus rutas y estáticos, y Swagger UI (solo en local)
                        .anyRequest().permitAll())
                .csrf(csrf -> csrf.spa())
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> error(json, res, HttpStatus.UNAUTHORIZED,
                                "Inicia sesión con Steam para usar esto.", null))
                        .accessDeniedHandler((req, res, ex) -> error(json, res, HttpStatus.FORBIDDEN,
                                "Petición rechazada: falta el token de seguridad o ha caducado. Recarga la página.", null)))
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .requestCache(cache -> cache.disable())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable);
        return http.build();
    }

    /** Los errores de los filtros, que van antes de los controladores, con el mismo JSON que el resto de la API. */
    static void error(JsonMapper json, HttpServletResponse res, HttpStatus status, String message, Integer retryAfter)
            throws IOException {
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        json.writeValue(res.getOutputStream(), new ApiError(message, retryAfter, CorrelationIdFilter.current()));
    }

    /**
     * Spring Security genera el token CSRF solo cuando alguien lo pide. Este filtro lo pide en cada petición para
     * que la cookie XSRF-TOKEN exista desde la primera respuesta y Angular la tenga antes del primer POST.
     */
    static final class CsrfCookieFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            if (token != null) token.getToken();
            chain.doFilter(request, response);
        }
    }
}

package io.github.lidtol.steambacklog.config;

import io.github.lidtol.steambacklog.dto.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Quién puede hacer qué.
 * <ul>
 *   <li>Lo público de Steam (bibliotecas, logros, etiquetas, duraciones) se puede consultar sin sesión.</li>
 *   <li>Guardar estados y duelos, las recomendaciones, las estadísticas y los datos de tu biblioteca exigen haber iniciado sesión con Steam,
 *       y siempre trabajan con el SteamID de la sesión.</li>
 *   <li>La sesión va en una cookie, así que las peticiones que cambian algo (POST, PUT, DELETE) llevan además un
 *       token CSRF: el servidor lo manda en la cookie XSRF-TOKEN y Angular lo devuelve en la cabecera X-XSRF-TOKEN.
 *       Otra web no puede leer esa cookie, así que no puede hacer cambios en tu nombre.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, JsonMapper json) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/state", "/api/status", "/api/dismissed", "/api/duels", "/api/recommendations/**", "/api/stats/**",
                                "/api/library/**")
                        .authenticated()
                        .anyRequest().permitAll())
                .csrf(csrf -> csrf.spa())
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> error(json, res, HttpStatus.UNAUTHORIZED,
                                "Inicia sesión con Steam para usar esto."))
                        .accessDeniedHandler((req, res, ex) -> error(json, res, HttpStatus.FORBIDDEN,
                                "Petición rechazada: falta el token de seguridad o ha caducado. Recarga la página.")))
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .requestCache(cache -> cache.disable())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable);
        return http.build();
    }

    /** Los errores de seguridad, con el mismo JSON que el resto de la API. */
    private static void error(JsonMapper json, HttpServletResponse res, HttpStatus status, String message)
            throws IOException {
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        json.writeValue(res.getOutputStream(), new ApiError(message, null));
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

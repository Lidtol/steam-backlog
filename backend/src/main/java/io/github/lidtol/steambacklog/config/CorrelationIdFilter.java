package io.github.lidtol.steambacklog.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Da a cada petición un identificador para seguirla en el log: el de la cabecera X-Correlation-ID si el cliente manda
 * uno válido, o uno nuevo si no. Va en el MDC (el patrón del log lo enseña en cada línea), en la cabecera de la
 * respuesta y en el JSON de los errores.
 *
 * <p>Es el primer filtro, antes que Spring Security: así también llevan identificador los 401, los 403 y los 429 del
 * límite por IP. El MDC vive en el hilo, así que se limpia siempre al terminar: si no, la siguiente petición que
 * atendiera ese hilo heredaría el identificador.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-ID";
    public static final String MDC_KEY = "correlationId";

    /** Lo que llega del cliente va a parar al log: solo letras, números y guiones, y no muy largo. */
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9-]{1,64}");

    /** El identificador de la petición que se está atendiendo en este hilo, o null fuera de una petición. */
    public static String current() {
        return MDC.get(MDC_KEY);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String received = request.getHeader(HEADER);
        String id = received != null && VALID.matcher(received).matches() ? received : UUID.randomUUID().toString();
        MDC.put(MDC_KEY, id);
        response.setHeader(HEADER, id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }
}

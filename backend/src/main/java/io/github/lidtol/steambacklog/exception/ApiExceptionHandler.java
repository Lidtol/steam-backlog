package io.github.lidtol.steambacklog.exception;

import io.github.lidtol.steambacklog.config.CorrelationIdFilter;
import io.github.lidtol.steambacklog.dto.ApiError;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Convierte los errores en el JSON que espera el frontend: { "error": "...", "retryAfter": 300 }.
 *
 * <p>Es el único sitio que decide los códigos HTTP de los errores: servicios y clientes de Steam lanzan una
 * {@link AppException} que dice qué ha pasado, y aquí se traduce a 400, 404, 409, 429 o 502.
 *
 * <p>Sin esto, los errores que no son AppException (un parámetro con texto donde va un número, un JSON roto, un
 * fallo inesperado...) salen con el JSON de Spring Boot, y el frontend solo podría enseñar «Bad Request».
 */
@RestControllerAdvice
class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** Si hay que esperar (429), los segundos van en el JSON y en la cabecera Retry-After, como en el límite por IP. */
    @ExceptionHandler(AppException.class)
    ResponseEntity<ApiError> handle(AppException e) {
        int status = switch (e) {
            case InvalidDataException x -> 400;
            case NotFoundException x -> 404;
            case ConflictException x -> 409;
            case PrivateProfileException x -> 409;
            case SteamRateLimitedException x -> 429;
            case SteamUnavailableException x -> 502;
        };
        Integer retryAfter = e instanceof SteamRateLimitedException limited ? limited.retryAfter() : null;
        // Un fallo de Steam no es culpa del usuario ni un error nuestro, pero hay que poder encontrarlo en el log: con el
        // X-Correlation-ID de la respuesta se llega a esta línea. WARN, porque la aplicación sigue funcionando.
        if (e instanceof SteamUnavailableException) log.warn("Steam no responde (502): {}", e.getMessage());
        if (e instanceof SteamRateLimitedException) log.warn("Steam limita las peticiones (429): reintentar en {} s", retryAfter);
        ResponseEntity.BodyBuilder res = ResponseEntity.status(status);
        if (retryAfter != null) res.header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter));
        return res.body(new ApiError(e.getMessage(), retryAfter, CorrelationIdFilter.current()));
    }

    /** ?explore=abc o ?short=quizas: se dice qué parámetro está mal y qué se esperaba. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiError> typeMismatch(MethodArgumentTypeMismatchException e) {
        return error(400, "El parámetro «" + e.getName() + "» " + expected(e.getRequiredType()) + ".");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ResponseEntity<ApiError> missingParameter(MissingServletRequestParameterException e) {
        return error(400, "Falta el parámetro «" + e.getParameterName() + "».");
    }

    /** El cuerpo no es JSON o no encaja con lo que espera el endpoint. El detalle de Jackson no ayuda al usuario. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> unreadableBody(HttpMessageNotReadableException e) {
        return error(400, "Los datos enviados no son un JSON válido.");
    }

    /**
     * Un parámetro de la URL que no cumple su anotación (@SteamId, @AppId, @DecimalMin...). El mensaje es el de la
     * anotación, ya en español. Si hay varios errores se enseña el primero (ordenados, para que sea siempre el mismo):
     * con uno ya se sabe qué corregir.
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ApiError> invalidParameter(HandlerMethodValidationException e) {
        return error(400, first(e.getAllErrors().stream().map(MessageSourceResolvable::getDefaultMessage).toList()));
    }

    /** Un cuerpo JSON con @Valid que no cumple sus anotaciones (@Size, @Positive...). */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> invalidBody(MethodArgumentNotValidException e) {
        return error(400, first(e.getBindingResult().getAllErrors().stream()
                .map(MessageSourceResolvable::getDefaultMessage).toList()));
    }

    /** La misma validación hecha fuera de un controlador (un servicio con @Validated). */
    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ApiError> constraintViolation(ConstraintViolationException e) {
        return error(400, first(e.getConstraintViolations().stream().map(ConstraintViolation::getMessage).toList()));
    }

    /**
     * Casi siempre, dos peticiones a la vez guardando lo mismo (dos pestañas, un doble clic) que chocan con una
     * restricción única. Es un conflicto, no un fallo del servidor: recargar lo resuelve. El mensaje de la base de
     * datos (tablas, columnas, SQL) se queda en el log.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ApiError> integrity(DataIntegrityViolationException e) {
        log.warn("Violación de integridad en la base de datos: {}", e.getMostSpecificCause().getMessage());
        return error(409, "Ese dato ya existe o choca con otro guardado. Recarga la página e inténtalo de nuevo.");
    }

    /**
     * Último recurso: la traza va al log y al cliente solo un mensaje genérico, para no enseñar detalles internos.
     *
     * <p>Las excepciones propias de Spring MVC (404 de un recurso que no existe, 405, 415...) implementan
     * ErrorResponse y ya saben su código: se respeta, porque no son fallos del servidor y convertirlas en 500
     * llenaría el log de errores falsos.
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unexpected(Exception e) {
        if (e instanceof ErrorResponse spring) {
            int status = spring.getStatusCode().value();
            return error(status, status == 404 ? "No existe esa dirección." : "Petición no válida (código " + status + ").");
        }
        log.error("Error inesperado", e);
        return error(500, "Algo ha fallado en el servidor. Inténtalo de nuevo en un rato.");
    }

    private static String first(List<String> messages) {
        return messages.stream().filter(m -> m != null && !m.isBlank()).sorted().findFirst()
                .orElse("Los datos enviados no son válidos.");
    }

    private static String expected(Class<?> type) {
        if (type == null) return "no tiene un valor válido";
        if (type == boolean.class || type == Boolean.class) return "tiene que ser verdadero o falso (true o false)";
        if (type.isPrimitive() || Number.class.isAssignableFrom(type)) return "tiene que ser un número";
        return "no tiene un valor válido";
    }

    private static ResponseEntity<ApiError> error(int status, String message) {
        return ResponseEntity.status(status).body(new ApiError(message, null, CorrelationIdFilter.current()));
    }
}

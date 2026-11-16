package io.github.lidtol.steambacklog;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Convierte los errores en el JSON que espera el frontend: { "error": "...", "retryAfter": 300 }. */
@RestControllerAdvice
class ApiExceptionHandler {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ApiError(String error, Integer retryAfter) {}

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiError> handle(ApiException e) {
        return ResponseEntity.status(e.status()).body(new ApiError(e.getMessage(), e.retryAfter()));
    }
}

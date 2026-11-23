package io.github.lidtol.steambacklog.exception;

import io.github.lidtol.steambacklog.dto.ApiError;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Convierte los errores en el JSON que espera el frontend: { "error": "...", "retryAfter": 300 }. */
@RestControllerAdvice
class ApiExceptionHandler {

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiError> handle(ApiException e) {
        return ResponseEntity.status(e.status()).body(new ApiError(e.getMessage(), e.retryAfter()));
    }
}

package io.github.lidtol.steambacklog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Error tal como lo espera el frontend: { "error": "...", "retryAfter": 300, "correlationId": "..." }.
 *
 * <p>{@code correlationId} es el de la cabecera X-Correlation-ID de la misma respuesta: con él se encuentran en el log
 * las líneas de esa petición (la traza de un 500, el aviso de un 409...).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(String error, Integer retryAfter, String correlationId) {}

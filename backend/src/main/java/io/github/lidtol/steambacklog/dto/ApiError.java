package io.github.lidtol.steambacklog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Error tal como lo espera el frontend: { "error": "...", "retryAfter": 300 }. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(String error, Integer retryAfter) {}

package io.github.lidtol.steambacklog.exception;

/** Steam ha limitado las peticiones y hay que esperar {@link #retryAfter()} segundos. Responde 429 con Retry-After. */
public final class SteamRateLimitedException extends AppException {

    private final int retryAfter;

    public SteamRateLimitedException(String message, int retryAfter) {
        super(message);
        this.retryAfter = retryAfter;
    }

    public int retryAfter() {
        return retryAfter;
    }
}

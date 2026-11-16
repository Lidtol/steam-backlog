package io.github.lidtol.steambacklog.exception;

/** Error que se devuelve al cliente tal cual: código HTTP, mensaje y, si Steam limita, segundos de espera. */
public class ApiException extends RuntimeException {

    private final int status;
    private final Integer retryAfter;

    public ApiException(int status, String message) {
        this(status, message, null);
    }

    public ApiException(int status, String message, Integer retryAfter) {
        super(message);
        this.status = status;
        this.retryAfter = retryAfter;
    }

    public int status() {
        return status;
    }

    public Integer retryAfter() {
        return retryAfter;
    }
}

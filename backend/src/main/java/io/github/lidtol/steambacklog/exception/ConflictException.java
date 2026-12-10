package io.github.lidtol.steambacklog.exception;

/** La petición es válida pero choca con lo que hay guardado ahora (aún no hay biblioteca descargada...). Se resuelve cambiando ese estado, no la petición. Responde 409. */
public final class ConflictException extends AppException {

    public ConflictException(String message) {
        super(message);
    }
}

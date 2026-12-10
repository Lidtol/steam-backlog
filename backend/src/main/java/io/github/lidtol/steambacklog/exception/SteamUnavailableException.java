package io.github.lidtol.steambacklog.exception;

/** Steam o su tienda no responden, tardan demasiado o devuelven algo que no se entiende. No es culpa del usuario ni de este servidor. Responde 502. */
public final class SteamUnavailableException extends AppException {

    public SteamUnavailableException(String message) {
        super(message);
    }
}

package io.github.lidtol.steambacklog.exception;

/**
 * Error de la aplicación que se le cuenta al usuario tal cual (el mensaje ya está en español y dice qué hacer).
 *
 * <p>No lleva código HTTP: servicios y clientes de Steam dicen <em>qué</em> ha pasado (no existe, choca con lo
 * guardado, Steam no responde...) y solo {@link ApiExceptionHandler}, en la capa web, decide con qué código se
 * responde. Es sellada para que ese {@code switch} sea exhaustivo: un tipo nuevo sin código no compila.
 */
public abstract sealed class AppException extends RuntimeException
        permits InvalidDataException, NotFoundException, ConflictException, PrivateProfileException,
                SteamUnavailableException, SteamRateLimitedException {

    protected AppException(String message) {
        super(message);
    }
}

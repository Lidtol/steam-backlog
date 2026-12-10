package io.github.lidtol.steambacklog.exception;

/**
 * Steam no deja ver la biblioteca o los logros porque el perfil es privado. Responde 409 y no 403: 403 es para
 * cuando a ti te falta permiso en esta API, y aquí la petición es correcta pero choca con el estado del perfil en
 * Steam (se arregla haciéndolo público, no iniciando sesión con otra cuenta).
 */
public final class PrivateProfileException extends AppException {

    public PrivateProfileException(String message) {
        super(message);
    }
}

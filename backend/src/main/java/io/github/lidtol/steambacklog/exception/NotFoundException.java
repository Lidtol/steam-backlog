package io.github.lidtol.steambacklog.exception;

/** Lo pedido no existe o no es tuyo: un perfil que Steam no conoce, un juego que no está en tu biblioteca. Responde 404. */
public final class NotFoundException extends AppException {

    public NotFoundException(String message) {
        super(message);
    }
}

package io.github.lidtol.steambacklog.exception;

/** Los datos recibidos no tienen sentido aunque tengan el formato correcto (un duelo cuyo ganador no es ninguno de los dos juegos, un estado que no existe...). Responde 400. */
public final class InvalidDataException extends AppException {

    public InvalidDataException(String message) {
        super(message);
    }
}

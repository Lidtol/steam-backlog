package io.github.lidtol.steambacklog.config;

import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * En producción la dirección pública tiene que venir fijada. Si no, el realm y el return_to del inicio de sesión
 * con Steam saldrían de la cabecera Host de cada petición, que la escribe el cliente: alguien podría hacer que Steam
 * mandara el inicio de sesión a otra web. Mejor que la app no arranque a que arranque mal.
 */
@Component
@Profile("prod")
public class PublicUrlCheck {

    // http solo para probar el docker compose en casa: los navegadores tratan localhost como seguro y aceptan
    // ahí la cookie Secure. Cualquier otra dirección tiene que ser https.
    private static final Pattern VALID = Pattern.compile("https://.+|http://(localhost|127\\.0\\.0\\.1)(:\\d+)?/?");

    public PublicUrlCheck(@Value("${app.public-url:}") String publicUrl) {
        if (publicUrl.isBlank()) {
            throw new IllegalStateException(
                    "Falta PUBLIC_URL: la dirección pública de la app (por ejemplo https://backlog.example.com), "
                            + "a la que vuelve Steam tras iniciar sesión.");
        }
        if (!VALID.matcher(publicUrl).matches()) {
            throw new IllegalStateException("PUBLIC_URL tiene que empezar por https:// (solo localhost puede ir "
                    + "por http). Ahora vale «" + publicUrl + "».");
        }
    }
}

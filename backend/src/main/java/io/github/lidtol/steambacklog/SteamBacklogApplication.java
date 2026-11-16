package io.github.lidtol.steambacklog;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Capas:
 * <ul>
 *   <li>{@code controller}: endpoints REST. Validan la entrada y llaman a los servicios.</li>
 *   <li>{@code service}: la lógica (bibliotecas, estados, recomendaciones, duraciones, estadísticas).</li>
 *   <li>{@code repository} y {@code model}: acceso a la base de datos con Spring Data JPA y sus entidades.</li>
 *   <li>{@code dto}: lo que entra y sale por la API.</li>
 *   <li>{@code steam}: Steam de verdad o falso. {@code auth}: inicio de sesión con Steam.</li>
 *   <li>{@code recommend}: los algoritmos de recomendación, sin dependencias de Spring (se prueban solos).</li>
 *   <li>{@code config}: seguridad y documentación de la API. {@code exception}: errores de la API.</li>
 * </ul>
 */
// Sin usuarios con contraseña: la única forma de iniciar sesión es Steam (no hace falta el usuario por defecto).
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class SteamBacklogApplication {

    public static void main(String[] args) {
        SpringApplication.run(SteamBacklogApplication.class, args);
    }
}

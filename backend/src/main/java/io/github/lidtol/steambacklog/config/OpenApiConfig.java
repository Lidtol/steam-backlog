package io.github.lidtol.steambacklog.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Documentación de la API, en /swagger-ui.html (interactiva) y /v3/api-docs (JSON). */
@Configuration
public class OpenApiConfig {

    /** Nombre del esquema de seguridad que usan los endpoints que exigen sesión. */
    public static final String SESSION = "sesion";

    @Bean
    OpenAPI openApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Steam Backlog API")
                        .version("0.1.0")
                        .description("""
                                API del backend de Steam Backlog.

                                **Sesión:** los endpoints con candado necesitan haber iniciado sesión con Steam. \
                                Abre [/api/auth/login](/api/auth/login) en esta misma pestaña, inicia sesión y \
                                vuelve aquí: la cookie de sesión se enviará sola. Las peticiones que cambian datos \
                                llevan además el token CSRF, que Swagger UI añade por ti.""")
                        .license(new License().name("MIT")))
                .components(new Components().addSecuritySchemes(SESSION, new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.COOKIE)
                        .name("JSESSIONID")
                        .description("Cookie de sesión que se obtiene al iniciar sesión con Steam.")));
    }
}

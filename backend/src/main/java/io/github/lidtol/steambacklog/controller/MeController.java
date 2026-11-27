package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.config.OpenApiConfig;
import io.github.lidtol.steambacklog.service.PrivacyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Tus datos en el servidor. */
@RestController
@RequestMapping("/api/me")
@Tag(name = "Tus datos", description = "Borrar todo lo que el servidor guarda de ti.")
@SecurityRequirement(name = OpenApiConfig.SESSION)
public class MeController {

    private final PrivacyService privacy;

    MeController(PrivacyService privacy) {
        this.privacy = privacy;
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Borra tus datos",
            description = "Borra tu perfil con tu biblioteca, estados, duelos, historial y logros, y cierra la sesión. "
                    + "Si vuelves a entrar, empiezas de cero.")
    public void delete(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                       @Parameter(hidden = true) Authentication auth,
                       HttpServletRequest request, HttpServletResponse response) {
        privacy.deleteAccount(steamid);
        // Igual que el logout: invalida la sesión y vacía el contexto de seguridad. Si no, la sesión seguiría
        // abierta y el siguiente guardado volvería a dar de alta el perfil.
        new SecurityContextLogoutHandler().logout(request, response, auth);
    }
}

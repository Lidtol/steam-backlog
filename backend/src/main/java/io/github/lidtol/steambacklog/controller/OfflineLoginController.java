package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.auth.OfflineSteamLogin;
import io.github.lidtol.steambacklog.steam.FakeSteamSource;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.HtmlUtils;

/** La "página de Steam" del modo offline: una lista de cuentas de prueba con las que iniciar sesión. */
@RestController
@Profile("offline")
@Hidden
class OfflineLoginController {

    private final FakeSteamSource steam;
    private final OfflineSteamLogin login;

    OfflineLoginController(FakeSteamSource steam, OfflineSteamLogin login) {
        this.steam = steam;
        this.login = login;
    }

    @GetMapping(value = OfflineSteamLogin.PAGE, produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> page(@RequestParam(name = "return_to", defaultValue = "") String returnTo) {
        // Solo se vuelve a nuestro propio callback: si no, esta página serviría para redirigir a cualquier web.
        String callback = ServletUriComponentsBuilder.fromCurrentContextPath().path(AuthController.CALLBACK).toUriString();
        if (!returnTo.startsWith(callback + "?")) return ResponseEntity.badRequest().body("return_to no válido");

        StringBuilder items = new StringBuilder();
        steam.accounts().forEach((steamid, vanity) -> items
                .append("<li><a href=\"")
                .append(HtmlUtils.htmlEscape(login.response(returnTo, steamid).toString()))
                .append("\">").append(HtmlUtils.htmlEscape(vanity)).append("</a> <small>")
                .append(steamid).append("</small></li>"));
        return ResponseEntity.ok("""
                <!doctype html>
                <html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Steam (modo offline)</title>
                <style>
                  body { font: 16px system-ui, sans-serif; max-width: 32rem; margin: 3rem auto; padding: 0 1rem;
                         background: #171a21; color: #c7d5e0; }
                  a { color: #66c0f4; font-weight: 600; } li { margin: .6rem 0; } small { opacity: .6; }
                </style></head>
                <body>
                  <h1>Iniciar sesión (Steam falso)</h1>
                  <p>Estás en modo offline: elige una cuenta de prueba. Con Steam de verdad aquí estaría su página
                     de inicio de sesión.</p>
                  <ul>%s</ul>
                </body></html>
                """.formatted(items));
    }
}

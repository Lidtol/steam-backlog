package io.github.lidtol.steambacklog.controller;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Las pantallas del front (/biblioteca, /estadisticas...) son rutas de Angular, no archivos: al recargar en una de
 * ellas, el navegador se la pide al servidor. Aquí se responde con index.html para que Angular arranque y pinte la
 * pantalla que toca.
 *
 * <p>Las rutas van una a una, igual que en app.routes.ts, en vez de con un patrón que lo capture todo: así /api/**
 * no se toca nunca, y una dirección que no existe sigue siendo un 404 en lugar de una app en blanco. A cambio, una
 * pantalla nueva hay que añadirla en los dos sitios (lo comprueba SpaRoutesTests).
 */
@Hidden
@Controller
public class SpaController {

    @GetMapping({"/biblioteca", "/que-jugar", "/descubrir", "/comparar", "/estadisticas"})
    public String app() {
        return "forward:/index.html";
    }
}

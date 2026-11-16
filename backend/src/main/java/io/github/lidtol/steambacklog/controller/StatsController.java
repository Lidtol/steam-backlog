package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.config.OpenApiConfig;
import io.github.lidtol.steambacklog.dto.CountsBody;
import io.github.lidtol.steambacklog.dto.StatsResponse;
import io.github.lidtol.steambacklog.service.StatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stats")
@Tag(name = "Estadísticas", description = "Evolución del backlog y estadísticas de la biblioteca del usuario.")
@SecurityRequirement(name = OpenApiConfig.SESSION)
public class StatsController {

    private final StatsService stats;

    StatsController(StatsService stats) {
        this.stats = stats;
    }

    @GetMapping
    @Operation(summary = "Estadísticas",
            description = "Totales, historial diario (último año), horas por etiqueta y juegos por año de última partida.")
    public StatsResponse stats(@Parameter(hidden = true) @AuthenticationPrincipal String steamid) {
        return stats.stats(steamid);
    }

    @PutMapping("/today")
    @Operation(summary = "Guarda la foto de hoy", description = "Juegos en cada estado. Si ya había una de hoy, se sustituye.")
    public ResponseEntity<Void> saveToday(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                          @RequestBody CountsBody body) {
        stats.saveToday(steamid, body.counts());
        return ResponseEntity.noContent().build();
    }
}

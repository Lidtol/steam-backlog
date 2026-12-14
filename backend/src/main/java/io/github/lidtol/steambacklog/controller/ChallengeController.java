package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.config.OpenApiConfig;
import io.github.lidtol.steambacklog.dto.ApiError;
import io.github.lidtol.steambacklog.dto.ChallengeBody;
import io.github.lidtol.steambacklog.dto.ChallengeDto;
import io.github.lidtol.steambacklog.model.ChallengeKind;
import io.github.lidtol.steambacklog.service.ChallengeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Retos del mes en curso: «pasar 3 juegos», «jugar 20 horas», «reducir el backlog en 5». */
@RestController
@RequestMapping("/api/challenges")
@Tag(name = "Retos", description = "Retos personales del mes, con el progreso sacado de las fotos diarias.")
@SecurityRequirement(name = OpenApiConfig.SESSION)
public class ChallengeController {

    private final ChallengeService challenges;

    ChallengeController(ChallengeService challenges) {
        this.challenges = challenges;
    }

    @GetMapping
    @Operation(summary = "Retos de este mes", description = "Cada reto con lo conseguido desde que empezó el mes.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Retos del mes (lista vacía si no hay)"),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public List<ChallengeDto> current(@Parameter(hidden = true) @AuthenticationPrincipal String steamid) {
        return challenges.current(steamid);
    }

    @PutMapping
    @Operation(summary = "Crea o cambia un reto de este mes", description = "Uno de cada tipo por mes: si ya existía, se cambia el objetivo.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Retos del mes tras el cambio"),
            @ApiResponse(responseCode = "400", description = "Tipo inventado u objetivo fuera de 1–1000", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Falta el token CSRF o ha caducado", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public List<ChallengeDto> set(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                  @Valid @RequestBody ChallengeBody body) {
        return challenges.set(steamid, ChallengeKind.of(body.kind()).orElseThrow(), body.target());
    }

    @DeleteMapping
    @Operation(summary = "Quita un reto de este mes")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Reto quitado (o no existía)"),
            @ApiResponse(responseCode = "400", description = "Tipo inventado", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Falta el token CSRF o ha caducado", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ResponseEntity<Void> remove(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                       @RequestParam(defaultValue = "")
                                       @Pattern(regexp = "pasar|horas|reducir", message = "kind tiene que ser pasar, horas o reducir.")
                                       String kind) {
        challenges.remove(steamid, ChallengeKind.of(kind).orElseThrow());
        return ResponseEntity.noContent().build();
    }
}

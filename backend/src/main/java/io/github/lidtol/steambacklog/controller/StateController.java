package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.config.OpenApiConfig;
import io.github.lidtol.steambacklog.dto.DuelBody;
import io.github.lidtol.steambacklog.dto.FeedbackBody;
import io.github.lidtol.steambacklog.dto.StateDto;
import io.github.lidtol.steambacklog.dto.StatusBody;
import io.github.lidtol.steambacklog.service.FeedbackService;
import io.github.lidtol.steambacklog.service.StateService;
import io.github.lidtol.steambacklog.validation.AppId;
import io.swagger.v3.oas.annotations.Operation;
import io.github.lidtol.steambacklog.dto.ApiError;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lo que el usuario decide sobre su biblioteca: estados elegidos a mano y respuestas a los duelos. Siempre es la del
 * usuario con sesión iniciada: el SteamID sale de la sesión, no de la petición, así que nadie puede tocar la de otro.
 */
@RestController
@RequestMapping("/api")
@Tag(name = "Mi biblioteca", description = "Estados y duelos del usuario con sesión iniciada.")
@SecurityRequirement(name = OpenApiConfig.SESSION)
public class StateController {

    private final StateService state;
    private final FeedbackService feedback;

    StateController(StateService state, FeedbackService feedback) {
        this.state = state;
        this.feedback = feedback;
    }

    @GetMapping("/state")
    @Operation(summary = "Estados y duelos guardados")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Estados, duelos y sugerencias descartadas"),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public StateDto state(@Parameter(hidden = true) @AuthenticationPrincipal String steamid) {
        return state.state(steamid);
    }

    @PostMapping("/state")
    @Operation(summary = "Mezcla lo guardado en el navegador",
            description = "Sube los estados, duelos y sugerencias descartadas que el servidor no tenga. Si ya hay algo guardado para un juego "
                    + "o duelo, gana el servidor. Solo cuentan los juegos de tu biblioteca guardada (409 si aún no hay "
                    + "ninguna). Devuelve el estado completo tras mezclar.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Estado completo tras mezclar"),
            @ApiResponse(responseCode = "400", description = "Cuerpo mal formado o demasiadas entradas", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Falta el token CSRF o ha caducado", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "409", description = "Aún no hay ninguna biblioteca guardada", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public StateDto merge(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                          @Valid @RequestBody StateDto local) {
        return state.merge(steamid, local);
    }

    @PutMapping("/status")
    @Operation(summary = "Cambia el estado de un juego", description = "Un estado vacío lo borra: vuelve a deducirse por horas y logros. Solo juegos de tu "
            + "biblioteca guardada (404 si no es tuyo, 409 si aún no hay ninguna); borrar se puede siempre.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Estado guardado (o borrado, si venía vacío)"),
            @ApiResponse(responseCode = "400", description = "appid mal formado, estado inventado o falta el campo status", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Falta el token CSRF o ha caducado", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "El juego no está en tu biblioteca", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "409", description = "Aún no hay ninguna biblioteca guardada", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public StatusBody setStatus(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                @RequestParam(defaultValue = "") @AppId String appid, @Valid @RequestBody StatusBody body) {
        return new StatusBody(state.setStatus(steamid, Long.parseLong(appid), body.status()));
    }

    @PutMapping("/dismissed")
    @Operation(summary = "Descarta la sugerencia de juego sin final",
            description = "Dices que el juego sí tiene final: si tienes todos sus logros, cuenta como pasado. "
                    + "Solo juegos de tu biblioteca guardada (404 si no es tuyo, 409 si aún no hay ninguna).")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Sugerencia descartada"),
            @ApiResponse(responseCode = "400", description = "appid mal formado", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Falta el token CSRF o ha caducado", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "El juego no está en tu biblioteca", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "409", description = "Aún no hay ninguna biblioteca guardada", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ResponseEntity<Void> dismissEndless(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                               @RequestParam(defaultValue = "") @AppId String appid) {
        state.dismissEndless(steamid, Long.parseLong(appid));
        return ResponseEntity.noContent().build();
    }

    /**
     * 201 si el duelo es nuevo y 200 si se ha actualizado uno que ya estaba.
     *
     * <p>Sin cabecera Location porque un duelo no tiene URL propia: no hay {@code GET /api/duels/{id}}, se leen todos
     * juntos en {@code GET /api/state}. Location es opcional en un 201 (RFC 9110, 15.3.2), pero lo que la RFC supone
     * cuando falta, que el recurso creado es la propia URL de la petición, aquí no se cumple: {@code /api/duels} es la
     * colección. Si los duelos tuvieran URL propia, lo correcto sería mandarla en Location.
     */
    @PostMapping("/duels")
    @Operation(summary = "Guarda la respuesta a un duelo", description = "201 si es nuevo; si ya estaba respondido, se actualiza y "
            + "responde 200. Los dos juegos tienen que ser de tu biblioteca guardada (404 si alguno no lo es, 409 si aún no hay ninguna).")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Duelo nuevo guardado"),
            @ApiResponse(responseCode = "200", description = "El duelo ya estaba respondido y se ha actualizado"),
            @ApiResponse(responseCode = "400", description = "Falta un campo, tipo equivocado o el ganador no es ninguno de los dos", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Falta el token CSRF o ha caducado", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "404", description = "Alguno de los dos juegos no está en tu biblioteca", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "409", description = "Aún no hay ninguna biblioteca guardada", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ResponseEntity<StatusBody> saveDuel(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                               @Valid @RequestBody DuelBody body) {
        boolean created = state.saveDuel(steamid, body.a(), body.b(), body.winner());
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).body(new StatusBody("ok"));
    }

    @GetMapping("/feedback")
    @Operation(summary = "Tus «me gusta» y «no me interesa»", description = "appid → like o dislike.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Tus opiniones"),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public Map<Long, String> feedback(@Parameter(hidden = true) @AuthenticationPrincipal String steamid) {
        Map<Long, String> out = new java.util.TreeMap<>();
        feedback.opinions(steamid).forEach((appid, o) -> out.put(appid, o > 0 ? "like" : "dislike"));
        return out;
    }

    @PutMapping("/feedback")
    @Operation(summary = "Me gusta / no me interesa",
            description = "Tu opinión sobre un juego, lo tengas o no: like, dislike o vacía para quitarla. Los dos "
                    + "recomendadores la usan: suma o resta el juego a tu perfil de gustos (así suben o bajan los "
                    + "parecidos) y lo que no te interesa deja de recomendarse.")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Opinión guardada (o quitada)"),
            @ApiResponse(responseCode = "400", description = "appid mal formado u opinión que no es like, dislike ni vacía", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Falta el token CSRF o ha caducado", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ResponseEntity<Void> setFeedback(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                            @RequestParam(defaultValue = "") @AppId String appid,
                                            @Valid @RequestBody FeedbackBody body) {
        int opinion = switch (body.opinion()) {
            case "like" -> 1;
            case "dislike" -> -1;
            default -> 0;
        };
        feedback.set(steamid, Long.parseLong(appid), opinion);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/duels")
    @Operation(summary = "Olvida todas tus respuestas a duelos",
            description = "Para volver a empezar cuando lo que elegiste hace tiempo ya no es lo que te apetece ahora. "
                    + "Los próximos torneos vuelven a preguntarlo todo y la afinidad deja de tener en cuenta los duelos.")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Duelos borrados (también si no había ninguno)"),
            @ApiResponse(responseCode = "401", description = "Sin sesión iniciada", content = @Content(schema = @Schema(implementation = ApiError.class))),
            @ApiResponse(responseCode = "403", description = "Falta el token CSRF o ha caducado", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public ResponseEntity<Void> resetDuels(@Parameter(hidden = true) @AuthenticationPrincipal String steamid) {
        state.resetDuels(steamid);
        return ResponseEntity.noContent().build();
    }
}

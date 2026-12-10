package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.config.OpenApiConfig;
import io.github.lidtol.steambacklog.dto.DuelBody;
import io.github.lidtol.steambacklog.dto.StateDto;
import io.github.lidtol.steambacklog.dto.StatusBody;
import io.github.lidtol.steambacklog.service.StateService;
import io.github.lidtol.steambacklog.validation.AppId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

    StateController(StateService state) {
        this.state = state;
    }

    @GetMapping("/state")
    @Operation(summary = "Estados y duelos guardados")
    public StateDto state(@Parameter(hidden = true) @AuthenticationPrincipal String steamid) {
        return state.state(steamid);
    }

    @PostMapping("/state")
    @Operation(summary = "Mezcla lo guardado en el navegador",
            description = "Sube los estados, duelos y sugerencias descartadas que el servidor no tenga. Si ya hay algo guardado para un juego "
                    + "o duelo, gana el servidor. Solo cuentan los juegos de tu biblioteca guardada (409 si aún no hay "
                    + "ninguna). Devuelve el estado completo tras mezclar.")
    public StateDto merge(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                          @Valid @RequestBody StateDto local) {
        return state.merge(steamid, local);
    }

    @PutMapping("/status")
    @Operation(summary = "Cambia el estado de un juego", description = "Un estado vacío lo borra: vuelve a deducirse por horas y logros. Solo juegos de tu "
            + "biblioteca guardada (404 si no es tuyo, 409 si aún no hay ninguna); borrar se puede siempre.")
    public StatusBody setStatus(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                @RequestParam(defaultValue = "") @AppId String appid, @Valid @RequestBody StatusBody body) {
        return new StatusBody(state.setStatus(steamid, Long.parseLong(appid), body.status()));
    }

    @PutMapping("/dismissed")
    @Operation(summary = "Descarta la sugerencia de juego sin final",
            description = "Dices que el juego sí tiene final: si tienes todos sus logros, cuenta como pasado. "
                    + "Solo juegos de tu biblioteca guardada (404 si no es tuyo, 409 si aún no hay ninguna).")
    public ResponseEntity<Void> dismissEndless(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                               @RequestParam(defaultValue = "") @AppId String appid) {
        state.dismissEndless(steamid, Long.parseLong(appid));
        return ResponseEntity.noContent().build();
    }

    /**
     * 201 si el duelo es nuevo y 200 si se ha actualizado uno que ya estaba. Sin cabecera Location: un duelo no tiene
     * URL propia (se leen todos juntos en GET /api/state), y sin Location el recurso creado es el de la propia URL
     * (RFC 9110, 15.3.2).
     */
    @PostMapping("/duels")
    @Operation(summary = "Guarda la respuesta a un duelo", description = "201 si es nuevo; si ya estaba respondido, se actualiza y "
            + "responde 200. Los dos juegos tienen que ser de tu biblioteca guardada (404 si alguno no lo es, 409 si aún no hay ninguna).")
    public ResponseEntity<StatusBody> saveDuel(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                               @Valid @RequestBody DuelBody body) {
        boolean created = state.saveDuel(steamid, body.a(), body.b(), body.winner());
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).body(new StatusBody("ok"));
    }
}

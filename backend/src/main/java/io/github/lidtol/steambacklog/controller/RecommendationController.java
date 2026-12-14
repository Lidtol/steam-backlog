package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.config.OpenApiConfig;
import io.github.lidtol.steambacklog.dto.BacklogGameDto;
import io.github.lidtol.steambacklog.dto.CompareDto;
import io.github.lidtol.steambacklog.dto.LikeThisDto;
import io.github.lidtol.steambacklog.dto.SimilarDto;
import io.github.lidtol.steambacklog.service.RecommendationService;
import io.github.lidtol.steambacklog.validation.AppId;
import io.github.lidtol.steambacklog.validation.SteamId;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/recommendations")
@Tag(name = "Recomendaciones", description = "Para el usuario con sesión iniciada (usan sus estados y duelos).")
@SecurityRequirement(name = OpenApiConfig.SESSION)
public class RecommendationController {

    private static final String EXPLORE = "explore debe estar entre 0 y 1.";
    private static final String HOURS = "hours debe estar entre 0,5 y 1000.";

    private final RecommendationService recommendations;

    RecommendationController(RecommendationService recommendations) {
        this.recommendations = recommendations;
    }

    @GetMapping("/backlog")
    @Operation(summary = "¿Qué juego me apetece pasarme ahora?",
            description = "Juegos candidatos de tu biblioteca, de más a menos recomendado. Con hours, solo los que "
                    + "caben en ese tiempo.")
    public List<BacklogGameDto> backlog(
            @Parameter(hidden = true) @AuthenticationPrincipal String steamid,
            @Parameter(description = "Cuánto azar se mezcla (0 a 1) para que la lista no sea siempre la misma")
            @RequestParam(defaultValue = "0.05")
            @DecimalMin(value = "0", message = EXPLORE) @DecimalMax(value = "1", message = EXPLORE) double explore,
            @Parameter(description = "Favorecer los juegos a los que les queda poco para acabar")
            @RequestParam(name = "short", defaultValue = "false") boolean preferShort,
            @Parameter(description = "Horas que tienes para jugar: solo salen los juegos a los que les quedan como mucho "
                    + "esas horas (duración estimada menos lo jugado). Los de duración desconocida salen siempre.")
            @RequestParam(required = false)
            @DecimalMin(value = "0.5", message = HOURS) @DecimalMax(value = "1000", message = HOURS) Double hours) {
        return recommendations.backlog(steamid, explore, preferShort, hours).stream().map(BacklogGameDto::from).toList();
    }

    @GetMapping("/like")
    @Operation(summary = "Parecidos a este",
            description = "Juegos de tu backlog (sin tocar, pendientes o en curso) con las etiquetas más parecidas a las "
                    + "de un juego de tu biblioteca, con las etiquetas que comparten. Vacío si aún no se conocen sus "
                    + "etiquetas. 404 si el juego no es tuyo.")
    public List<LikeThisDto> like(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                                  @Parameter(example = "646570") @RequestParam(defaultValue = "") @AppId String appid) {
        return recommendations.likeThis(steamid, Long.parseLong(appid)).stream().map(LikeThisDto::from).toList();
    }

    @GetMapping("/compare")
    @Operation(summary = "Compara tu biblioteca con la de otro perfil",
            description = "Compatibilidad (0 a 100, el mismo parecido entre perfiles que usa el colaborativo), juegos "
                    + "en común y juegos suyos que te encajarían por tus gustos. El otro perfil tiene que ser público "
                    + "(se descarga si aún no está guardado). 400 si es el tuyo.")
    public CompareDto compare(@Parameter(hidden = true) @AuthenticationPrincipal String steamid,
                              @Parameter(example = "76561198000000002") @RequestParam(name = "steamid", defaultValue = "") @SteamId String other) {
        return CompareDto.from(other, recommendations.compare(steamid, other));
    }

    @GetMapping("/similar")
    @Operation(summary = "¿Qué juegos me recomiendas?",
            description = "Juegos que no tienes: los que juegan los perfiles más parecidos al tuyo y los del catálogo "
                    + "cuyas etiquetas encajan con lo que juegas. Cada uno dice de dónde sale (source: vecinos o "
                    + "contenido). Con pocos perfiles parecidos pesa más el contenido.")
    public SimilarDto similar(@Parameter(hidden = true) @AuthenticationPrincipal String steamid) {
        return SimilarDto.from(recommendations.similar(steamid));
    }
}

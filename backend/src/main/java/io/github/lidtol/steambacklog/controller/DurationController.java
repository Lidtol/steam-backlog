package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.dto.DurationDto;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.service.DurationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/durations")
@Tag(name = "Steam")
public class DurationController {

    private final DurationService durations;
    private final OwnedGameRepository owned;

    DurationController(DurationService durations, OwnedGameRepository owned) {
        this.durations = durations;
        this.owned = owned;
    }

    @GetMapping
    @Operation(summary = "Duración estimada de los juegos de una biblioteca",
            description = "appid → horas para pasarlo, estimadas con los perfiles guardados. Solo aparecen los juegos "
                    + "de los que hay datos suficientes. Usa la biblioteca guardada: hay que cargarla antes con /api/games.")
    public Map<Long, DurationDto> durations(
            @Parameter(example = "76561198000000001") @RequestParam(defaultValue = "") String steamid) {
        Checks.steamId(steamid);
        return durations.estimate(owned.findBySteamid(steamid).stream().map(OwnedGame::getAppid).toList());
    }
}

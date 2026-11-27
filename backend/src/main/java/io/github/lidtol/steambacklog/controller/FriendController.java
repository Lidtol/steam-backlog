package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.config.OpenApiConfig;
import io.github.lidtol.steambacklog.dto.FriendDto;
import io.github.lidtol.steambacklog.service.FriendService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/friends")
@Tag(name = "Amigos", description = "Tus amigos de Steam y sus bibliotecas.")
@SecurityRequirement(name = OpenApiConfig.SESSION)
public class FriendController {

    private final FriendService friends;

    FriendController(FriendService friends) {
        this.friends = friends;
    }

    @GetMapping
    @Operation(summary = "Mis amigos de Steam",
            description = "Nombre, avatar, cuántos juegos tiene cada uno y cuántos tenéis en común, primero los que más "
                    + "comparten contigo. games es null si su biblioteca aún no se ha descargado y 0 si es privada. "
                    + "Vacía si tu lista de amigos es privada.")
    public List<FriendDto> friends(@Parameter(hidden = true) @AuthenticationPrincipal String steamid) {
        return friends.friends(steamid);
    }
}

package io.github.lidtol.steambacklog.controller;

import io.github.lidtol.steambacklog.config.OpenApiConfig;
import io.github.lidtol.steambacklog.dto.CatalogEntryDto;
import io.github.lidtol.steambacklog.dto.EnrichmentDto;
import io.github.lidtol.steambacklog.service.EnrichmentService;
import io.github.lidtol.steambacklog.service.LibraryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.HashMap;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lo que el servidor va sabiendo de los juegos de tu biblioteca (la guardada al cargarla). */
@RestController
@RequestMapping("/api/library")
@Tag(name = "Biblioteca", description = "Datos de la tienda de los juegos de tu biblioteca, que se completan solos.")
@SecurityRequirement(name = OpenApiConfig.SESSION)
public class LibraryController {

    private final EnrichmentService enrichment;
    private final LibraryService libraries;

    LibraryController(EnrichmentService enrichment, LibraryService libraries) {
        this.enrichment = enrichment;
        this.libraries = libraries;
    }

    @GetMapping("/enrichment")
    @Operation(summary = "Progreso del enriquecimiento",
            description = "Juegos de tu biblioteca pendientes de datos de la tienda (ficha, etiquetas y reseñas), los "
                    + "que ya los tienen y los que han fallado. El servidor los pide en segundo plano.")
    public EnrichmentDto enrichment(@Parameter(hidden = true) @AuthenticationPrincipal String steamid) {
        return enrichment.progress(steamid);
    }

    @GetMapping("/catalog")
    @Operation(summary = "Etiquetas y juegos sin final de tu biblioteca",
            description = "Por appid, las etiquetas (de más a menos votada) y si parece un juego sin final. Solo salen "
                    + "los juegos de los que ya se sabe algo.")
    public Map<Long, CatalogEntryDto> catalog(@Parameter(hidden = true) @AuthenticationPrincipal String steamid) {
        Map<Long, CatalogEntryDto> out = new HashMap<>();
        libraries.catalog(steamid).forEach((appid, known) -> out.put(appid, CatalogEntryDto.from(known)));
        return out;
    }
}

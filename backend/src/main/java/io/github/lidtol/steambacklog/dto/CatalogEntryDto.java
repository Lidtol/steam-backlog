package io.github.lidtol.steambacklog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.lidtol.steambacklog.steam.GameCatalog;
import java.util.List;

/** Lo que el servidor sabe de un juego de tu biblioteca: etiquetas (de más a menos votada) y, si se sabe, la tienda. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CatalogEntryDto(List<String> tags, StoreInfoDto store) {

    public static CatalogEntryDto from(GameCatalog.Known k) {
        return new CatalogEntryDto(k.tags(), StoreInfoDto.from(k.store()));
    }
}

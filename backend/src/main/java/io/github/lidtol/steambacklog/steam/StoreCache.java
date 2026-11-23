package io.github.lidtol.steambacklog.steam;

import io.github.lidtol.steambacklog.steam.SteamSource.Reviews;
import io.github.lidtol.steambacklog.steam.SteamSource.StoreInfo;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Caché en disco de lo que se ha leído de la tienda, para no volver a pedirlo nunca. */
@Component
@Profile("!offline") // en modo offline se usa FakeSteamSource
class StoreCache {

    record Data(Map<String, StoreInfo> store, Map<String, List<String>> tags, Map<String, Reviews> reviews) {}

    private final Path file;
    private final JsonMapper json;
    final Map<String, StoreInfo> store = new ConcurrentHashMap<>();
    final Map<String, List<String>> tags = new ConcurrentHashMap<>();
    final Map<String, Reviews> reviews = new ConcurrentHashMap<>();

    StoreCache(@Value("${steam.cache-file}") String file, JsonMapper json) {
        this.file = Path.of(file);
        this.json = json;
        try {
            Data d = json.readValue(Files.readString(this.file), Data.class);
            if (d.store() != null) store.putAll(d.store());
            if (d.tags() != null) tags.putAll(d.tags());
            if (d.reviews() != null) reviews.putAll(d.reviews());
        } catch (Exception e) {
            // no existe o no se puede leer: se empieza vacía
        }
    }

    synchronized void save() {
        try {
            Files.writeString(file, json.writeValueAsString(new Data(store, tags, reviews)));
        } catch (Exception e) {
            // no es crítico
        }
    }
}

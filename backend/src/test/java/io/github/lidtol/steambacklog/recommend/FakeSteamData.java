package io.github.lidtol.steambacklog.recommend;

import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Los datos del Steam falso (src/main/resources/fake-steam) tal como los ve un recomendador, sin Spring ni BD. */
final class FakeSteamData {

    /** {@code tags}: las 10 más votadas, de más a menos, como las guarda el catálogo. */
    record CatalogGame(long appid, String name, long positive, List<String> tags) {}

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private FakeSteamData() {}

    /** Bibliotecas de todos los perfiles, por SteamID, en el orden del fichero (los privados salen vacíos). */
    static Map<String, List<Played>> profiles() {
        Map<String, List<Played>> out = new LinkedHashMap<>();
        for (var profile : read("fake-steam/owned-games.json").properties()) {
            List<Played> games = new ArrayList<>();
            for (JsonNode g : profile.getValue().path("response").path("games")) {
                games.add(new Played(g.path("appid").asLong(), g.path("name").asString(), g.path("playtime_forever").asLong()));
            }
            out.put(profile.getKey(), games);
        }
        return out;
    }

    static Map<Long, CatalogGame> catalog() {
        Map<Long, CatalogGame> out = new LinkedHashMap<>();
        for (var entry : read("fake-steam/catalog.json").properties()) {
            JsonNode g = entry.getValue();
            List<String> tags = g.path("tags").properties().stream()
                    .sorted(Comparator.comparingInt((Map.Entry<String, JsonNode> t) -> t.getValue().asInt()).reversed())
                    .limit(10)
                    .map(Map.Entry::getKey)
                    .toList();
            long appid = g.path("appid").asLong();
            out.put(appid, new CatalogGame(appid, g.path("name").asString(), g.path("positive").asLong(), tags));
        }
        return out;
    }

    private static JsonNode read(String path) {
        try (InputStream in = FakeSteamData.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("No está " + path + " en el classpath");
            return JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

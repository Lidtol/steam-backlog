package io.github.lidtol.steambacklog.steam;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lee las etiquetas de usuario de la página de un juego en la tienda. Va aparte porque es lo más frágil del proyecto:
 * si Steam cambia la página, solo hay que tocar esta clase (y su fixture en los tests).
 * <p>
 * Por qué scraping: la alternativa con API sería IStoreBrowseService/GetItems con {@code include_tag_count}, que
 * según la documentación no oficial devuelve {@code tagids} con su peso, pero solo los números: los nombres habría
 * que traducirlos con IStoreService/GetTagList. No se ha podido comprobar (la red donde se desarrolló bloquea Steam),
 * así que queda pendiente probarlo y, si funciona, sustituir esta clase.
 */
final class StoreTagScraper {

    /** Las etiquetas que da la tienda (como mucho). */
    static final int MAX_TAGS = 10;

    /** Lista completa en JSON, la que usa el diálogo «+» de la página. */
    private static final Pattern TAG_MODAL = Pattern.compile("InitAppTagModal\\(\\s*\\d+,\\s*(\\[[^\\]]*\\])");
    /** Si no está la anterior, los enlaces visibles de las etiquetas. */
    private static final Pattern TAG_LINK = Pattern.compile("class=\"app_tag\"[^>]*>\\s*([^<]+?)\\s*<");

    private StoreTagScraper() {}

    /** Etiquetas de más a menos votada; vacía si la página no las trae (o ha cambiado de forma). */
    static List<String> tags(String html, JsonMapper json) {
        List<String> tags = new ArrayList<>();
        Matcher modal = TAG_MODAL.matcher(html);
        if (modal.find()) {
            try {
                for (JsonNode t : json.readTree(modal.group(1))) tags.add(t.path("name").asString());
            } catch (JacksonException e) {
                // se prueba el otro método
            }
        }
        if (tags.isEmpty()) {
            Matcher link = TAG_LINK.matcher(html);
            while (link.find()) {
                String t = decode(link.group(1));
                if (!t.equals("+")) tags.add(t);
            }
        }
        return List.copyOf(tags.subList(0, Math.min(MAX_TAGS, tags.size())));
    }

    private static String decode(String s) {
        return s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">");
    }
}

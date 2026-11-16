package io.github.lidtol.steambacklog;

import static io.github.lidtol.steambacklog.ApiController.checkSteamId;

import io.github.lidtol.steambacklog.BacklogScorer.Scored;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/recommendations")
class RecommendationController {

    private final Recommendations recommendations;

    RecommendationController(Recommendations recommendations) {
        this.recommendations = recommendations;
    }

    /**
     * Juegos candidatos de tu biblioteca, de más a menos recomendado.
     * {@code explore} (0 a 1) es cuánto azar se mezcla para que la lista no sea siempre la misma.
     */
    @GetMapping("/backlog")
    List<Scored> backlog(@RequestParam(defaultValue = "") String steamid, @RequestParam(defaultValue = "0.05") double explore) {
        checkSteamId(steamid);
        if (!(explore >= 0 && explore <= 1)) throw new ApiException(400, "explore debe estar entre 0 y 1.");
        return recommendations.backlog(steamid, explore);
    }

    /** Juegos que no tienes y que juegan los perfiles más parecidos al tuyo. */
    @GetMapping("/similar")
    SimilarScorer.Result similar(@RequestParam(defaultValue = "") String steamid) {
        checkSteamId(steamid);
        return recommendations.similar(steamid);
    }
}

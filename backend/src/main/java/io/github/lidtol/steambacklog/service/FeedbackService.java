package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.model.GameFeedback;
import io.github.lidtol.steambacklog.model.SteamAppKey;
import io.github.lidtol.steambacklog.repository.GameFeedbackRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * «Me gusta» y «No me interesa» de las recomendaciones. Se puede opinar de cualquier juego, también de los que no
 * tienes: es lo normal en /descubrir.
 */
@Service
public class FeedbackService {

    private final GameFeedbackRepository feedback;
    private final ProfileRepository profiles;

    FeedbackService(GameFeedbackRepository feedback, ProfileRepository profiles) {
        this.feedback = feedback;
        this.profiles = profiles;
    }

    /** appid → 1 (me gusta) o -1 (no me interesa). */
    @Transactional(readOnly = true)
    public Map<Long, Integer> opinions(String steamid) {
        return feedback.findBySteamid(steamid).stream()
                .collect(Collectors.toMap(GameFeedback::getAppid, GameFeedback::getOpinion, (a, b) -> a, TreeMap::new));
    }

    /** Guarda la opinión (1 o -1), o la quita con 0. */
    @Transactional
    public void set(String steamid, long appid, int opinion) {
        SteamAppKey key = new SteamAppKey(steamid, appid);
        if (opinion == 0) {
            feedback.deleteById(key);
            return;
        }
        profiles.ensure(steamid);
        feedback.findById(key).ifPresentOrElse(f -> f.setOpinion(opinion),
                () -> feedback.save(new GameFeedback(steamid, appid, opinion)));
    }
}

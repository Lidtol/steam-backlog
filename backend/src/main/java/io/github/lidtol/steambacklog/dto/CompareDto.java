package io.github.lidtol.steambacklog.dto;

import io.github.lidtol.steambacklog.recommend.Compare;
import java.util.List;

/**
 * Tu biblioteca comparada con la de otro perfil. {@code compatibility}: de 0 a 100. {@code common}: los juegos que
 * tenéis los dos (como mucho 20; {@code commonCount} dice cuántos son). {@code forYou}: juegos suyos que te
 * encajarían, de más a menos.
 */
public record CompareDto(String steamid, int compatibility, int commonCount, List<CommonGame> common,
                         List<Pick> forYou) {

    /** Horas de cada uno en un juego que tenéis los dos. */
    public record CommonGame(long appid, String name, double myHours, double theirHours) {}

    /** {@code reasons}: tus etiquetas con las que encaja (vacía si aún no se conocen las suyas). */
    public record Pick(long appid, String name, double theirHours, List<String> reasons) {}

    public static CompareDto from(String steamid, Compare.Result r) {
        return new CompareDto(
                steamid,
                (int) Math.round(r.compatibility() * 100),
                r.commonCount(),
                r.common().stream().map(c -> new CommonGame(c.appid(), c.name(), hours(c.myMinutes()), hours(c.theirMinutes()))).toList(),
                r.forYou().stream().map(p -> new Pick(p.appid(), p.name(), hours(p.theirMinutes()), p.reasons())).toList());
    }

    private static double hours(long minutes) {
        return Math.round(minutes / 6.0) / 10.0;
    }
}

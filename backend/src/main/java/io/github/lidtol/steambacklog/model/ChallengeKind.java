package io.github.lidtol.steambacklog.model;

import java.util.Arrays;
import java.util.Optional;

/** Los tipos de reto mensual, con el texto con que se guardan y cómo se leen en español. */
public enum ChallengeKind {
    /** Juegos que pasan a «pasado» durante el mes. */
    PASAR("pasar", "Pasar %d %s", "juego", "juegos"),
    /** Horas jugadas durante el mes (de toda la biblioteca). */
    HORAS("horas", "Jugar %d %s", "hora", "horas"),
    /** Juegos que salen del backlog (sin tocar, pendientes y en curso) durante el mes. */
    REDUCIR("reducir", "Reducir el backlog en %d %s", "juego", "juegos");

    private final String value;
    private final String label;
    private final String one;
    private final String many;

    ChallengeKind(String value, String label, String one, String many) {
        this.value = value;
        this.label = label;
        this.one = one;
        this.many = many;
    }

    public String value() {
        return value;
    }

    /** «Pasar 3 juegos», «Jugar 1 hora». */
    public String label(int target) {
        return label.formatted(target, target == 1 ? one : many);
    }

    public static Optional<ChallengeKind> of(String value) {
        return Arrays.stream(values()).filter(k -> k.value.equals(value)).findFirst();
    }
}

package io.github.lidtol.steambacklog.recommend;

import io.github.lidtol.steambacklog.model.Status;

/**
 * Decide en qué estado está un juego. Es el único sitio que lo decide: lo usan los recomendadores, las estadísticas, la
 * foto diaria y lo que se le manda al frontend. Las reglas son las que tenía {@code statusOf} en backlog.ts, sin
 * cambiar ninguna:
 * <ol>
 *   <li>El estado elegido a mano siempre gana.</li>
 *   <li>Con todos los logros (y al menos uno) es "pasado", salvo que parezca un juego sin final y no hayas descartado
 *       esa sugerencia: en un MMO tener todos los logros no significa haberlo acabado.</li>
 *   <li>Si no, por horas: "sin_tocar" si no lo has abierto y "pendiente" si sí.</li>
 * </ol>
 * "Sin final" nunca se pone solo: el catálogo solo lo sugiere y lo confirma el usuario.
 */
public final class StatusResolver {

    private StatusResolver() {}

    /**
     * @param manual    estado elegido a mano, o null
     * @param unlocked  logros conseguidos, o null si aún no se han consultado
     * @param total     logros del juego, o null si aún no se han consultado
     * @param endless   el catálogo dice que parece un juego sin final
     * @param dismissed el usuario ha descartado esa sugerencia
     */
    public static Status resolve(Status manual, long minutes, Integer unlocked, Integer total, boolean endless,
                                 boolean dismissed) {
        if (manual != null) return manual;
        boolean allAchievements = total != null && total > 0 && unlocked != null && unlocked.equals(total);
        if (allAchievements && !(endless && !dismissed)) return Status.PASADO;
        return minutes == 0 ? Status.SIN_TOCAR : Status.PENDIENTE;
    }
}

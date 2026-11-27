package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.repository.ProfileRepository;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Qué datos se guardan y cuánto tiempo.
 * <ul>
 *   <li>Quien inicia sesión puede borrar todo lo suyo. Basta con borrar el perfil: las claves foráneas (V5, V8)
 *       tienen ON DELETE CASCADE y la base de datos se lleva con él su biblioteca, estados, duelos, fotos diarias,
 *       logros y sugerencias descartadas.</li>
 *   <li>Los perfiles de terceros (amigos de un usuario o perfiles que alguien consultó) no han dado su permiso, así
 *       que no se guardan para siempre: si nunca han iniciado sesión y nadie carga su biblioteca en
 *       {@code app.retention.days} días, se borran. Los amigos de quien sigue usando la app no caducan, porque sus
 *       bibliotecas se vuelven a descargar cada semana al pedir recomendaciones (LibraryService.FRESH).</li>
 * </ul>
 */
@Service
public class PrivacyService {

    private final ProfileRepository profiles;
    private final Duration retention;

    PrivacyService(ProfileRepository profiles, @Value("${app.retention.days:30}") int retentionDays) {
        this.profiles = profiles;
        this.retention = Duration.ofDays(retentionDays);
    }

    /** Anota el inicio de sesión: desde ese momento el perfil es de un usuario y la limpieza no lo toca. */
    public void recordLogin(String steamid) {
        profiles.ensure(steamid);
        profiles.markLogin(steamid, Instant.now());
    }

    public void deleteAccount(String steamid) {
        profiles.deleteBySteamid(steamid);
    }

    /** Una vez al día, de madrugada, que es cuando menos se usa la app. */
    @Scheduled(cron = "${app.retention.cron:0 30 4 * * *}")
    void purgeDaily() {
        purge(Instant.now());
    }

    /**
     * Borra los perfiles de terceros que no se consultan desde hace más de {@code app.retention.days} días. Recibe
     * la hora actual para poder probarlo con fechas simuladas.
     *
     * @return cuántos perfiles se han borrado
     */
    public int purge(Instant now) {
        return profiles.deleteStale(now.minus(retention));
    }
}

-- RGPD mínimo: cuándo inició sesión cada perfil por última vez (null si nunca). Los perfiles que nunca han iniciado
-- sesión son de terceros (amigos o perfiles consultados) y se borran si nadie los consulta en un tiempo
-- (PrivacyService). Los que sí han iniciado sesión solo se borran cuando su dueño lo pide.
alter table profile add column last_login_at datetime(6);

-- Hasta ahora no se anotaba el inicio de sesión. Estados, duelos, fotos diarias y sugerencias descartadas solo se
-- guardan con sesión, así que quien tenga alguno ha iniciado sesión alguna vez: se le pone la hora de la migración
-- para que la primera limpieza no borre a los usuarios de verdad.
update profile set last_login_at = current_timestamp(6)
where steamid in (select steamid from game_status)
   or steamid in (select steamid from duel)
   or steamid in (select steamid from library_snapshot)
   or steamid in (select steamid from endless_dismissed);

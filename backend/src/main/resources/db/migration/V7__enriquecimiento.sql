-- Enriquecimiento en segundo plano: la cola de juegos de los que hay que pedir a la tienda la ficha, las etiquetas y
-- las reseñas vive en la propia tabla game. Así sobrevive a los reinicios del backend sin código extra y el progreso
-- de cada usuario sale de una consulta.
--
-- enrich_state: null si nunca se ha encolado, 'pending' en cola, 'done' hecho, 'failed' tras varios intentos fallidos.
-- enrich_priority: 0 primero (tus juegos más jugados, que forman tu perfil), 1 los no jugados (el backlog), 2 el resto.
-- enrich_next_at: no se coge antes de esta hora. Sirve para esperar entre reintentos, para respetar un 429 de Steam
-- y como reserva: quien coge un juego la adelanta unos minutos para que nadie más lo coja mientras lo procesa.
-- enriched_at: cuándo se completó por última vez (pasado un tiempo, los datos se consideran antiguos).
alter table game add column enrich_state    varchar(10);
alter table game add column enrich_priority int not null default 2;
alter table game add column enrich_attempts int not null default 0;
alter table game add column enrich_next_at  datetime(6);
alter table game add column enrich_error    varchar(255);
alter table game add column enriched_at     datetime(6);

-- El proceso busca siempre el siguiente juego pendiente por prioridad.
create index idx_game_enrich on game (enrich_state, enrich_priority, appid);

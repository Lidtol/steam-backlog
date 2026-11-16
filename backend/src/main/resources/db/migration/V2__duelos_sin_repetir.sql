-- Hibernate nunca llegó a crear la restricción única de duel: la entidad pedía (steamid, app_a, app_b), pero las
-- columnas se llamaban appa y appb, así que fallaba en silencio. Se quitan los duelos repetidos que hayan podido
-- colarse (se queda el más reciente) y se crea la restricción con los nombres buenos.
delete from duel
where id not in (select id from (select max(id) as id from duel group by steamid, appa, appb) as ultimos);

alter table duel add constraint uk_duel unique (steamid, appa, appb);

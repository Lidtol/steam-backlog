-- Logros en el servidor. Hasta ahora los pedía el navegador juego a juego y vivían solo en su localStorage, así que el
-- backend no sabía qué juegos estaban pasados por logros y los seguía recomendando.

-- Cuántos logros tiene el juego, según la ficha de la tienda (null si aún no se sabe). Sirve para no preguntar por
-- los logros de un usuario en juegos que no tienen ninguno.
alter table game add column achievements_total int;

-- Logros de cada usuario en cada juego. También es la cola de qué falta por preguntar a Steam, como game con V7:
-- state 'pending' en cola, 'done' consultado, 'failed' si Steam no los dio (perfil privado...). unlocked y total son
-- null hasta la primera consulta buena. minutes: minutos jugados cuando se encoló; si vuelves a jugar, cambian y el
-- juego vuelve a la cola. priority: 0 tu biblioteca, 1 la de otros perfiles que miras (tus amigos).
create table achievement_progress (
    steamid    varchar(17) not null,
    appid      bigint      not null,
    unlocked   int,
    total      int,
    minutes    bigint      not null,
    state      varchar(10) not null,
    priority   int         not null,
    updated_at datetime(6) not null,
    primary key (steamid, appid),
    constraint fk_achievement_progress_profile foreign key (steamid) references profile (steamid) on delete cascade
);
-- El proceso busca siempre lo siguiente pendiente por prioridad.
create index idx_achievement_queue on achievement_progress (state, priority, updated_at);

-- Sugerencias de "juego sin final" que el usuario ha descartado ("sí que tiene final"). Antes solo estaban en el
-- navegador, pero cambian el estado: un juego sin final con todos los logros no cuenta como pasado salvo que la
-- sugerencia esté descartada.
create table endless_dismissed (
    steamid varchar(17) not null,
    appid   bigint      not null,
    primary key (steamid, appid),
    constraint fk_endless_dismissed_profile foreign key (steamid) references profile (steamid) on delete cascade
);

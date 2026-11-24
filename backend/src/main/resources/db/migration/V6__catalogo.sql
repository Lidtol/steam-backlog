-- Catálogo de juegos en la base de datos. Hasta ahora lo que se leía de la tienda (etiquetas, reseñas y si el juego
-- tiene final) vivía en cache.json: un fichero que se reescribía entero con cada etiqueta, no se podía compartir
-- entre varias instancias y se perdía en un contenedor. Los datos de ese fichero se descartan: es una caché y se
-- vuelve a rellenar sola al consultar la tienda.

-- Un juego de Steam, tenga dueño o no. store_state: null si aún no se ha consultado la tienda, 'missing' si la
-- tienda no lo conoce y 'found' si sí. endless_reason: por qué no tiene final ("MMO", "solo multijugador") o ''
-- si lo tiene. Las reseñas son null mientras no se conozcan.
create table game (
    appid            bigint       not null,
    name             varchar(255),
    header_image     varchar(512),
    app_type         varchar(20),
    store_state      varchar(10),
    endless_reason   varchar(40),
    reviews_positive bigint,
    reviews_negative bigint,
    updated_at       datetime(6)  not null,
    primary key (appid)
);

-- Cada etiqueta de usuario de la tienda se guarda una sola vez.
create table tag (
    id   bigint       not null auto_increment,
    name varchar(100) not null,
    primary key (id),
    constraint uk_tag_name unique (name)
);

-- Etiquetas de cada juego (N:M). sort_order: 0 es la más votada. Si se borra un juego, se van sus etiquetas;
-- una etiqueta que aún use algún juego no se puede borrar.
create table game_tag (
    appid      bigint not null,
    tag_id     bigint not null,
    sort_order int    not null,
    primary key (appid, tag_id),
    constraint fk_game_tag_game foreign key (appid) references game (appid) on delete cascade,
    constraint fk_game_tag_tag foreign key (tag_id) references tag (id)
);
-- Para buscar los juegos de una etiqueta (la PK solo sirve para ir del juego a sus etiquetas).
create index idx_game_tag_tag on game_tag (tag_id);

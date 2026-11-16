-- Esquema tal y como lo creaba Hibernate (ddl-auto=update) antes de usar Flyway.
-- En una base de datos que ya existía, Flyway no ejecuta este script: la marca como versión 1
-- (spring.flyway.baseline-on-migrate) y aplica solo las migraciones siguientes.
-- Las columnas de duel se llaman appa y appb porque así las nombró Hibernate.

create table profile (
    steamid    varchar(17) not null,
    library_at datetime(6),
    primary key (steamid)
);

create table owned_game (
    id      bigint       not null auto_increment,
    steamid varchar(17)  not null,
    appid   bigint       not null,
    name    varchar(255),
    minutes bigint       not null,
    primary key (id),
    constraint uk_owned_game unique (steamid, appid)
);
create index idx_owned_game_appid on owned_game (appid);

create table game_status (
    id      bigint      not null auto_increment,
    steamid varchar(17) not null,
    appid   bigint      not null,
    status  varchar(20) not null,
    primary key (id),
    constraint uk_game_status unique (steamid, appid)
);

create table duel (
    id      bigint      not null auto_increment,
    steamid varchar(17) not null,
    appa    bigint      not null,
    appb    bigint      not null,
    winner  bigint      not null,
    primary key (id)
);

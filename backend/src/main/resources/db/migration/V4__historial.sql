-- Una foto al día del backlog de cada usuario (juegos en cada estado y minutos jugados), para ver su evolución.
create table library_snapshot (
    id         bigint      not null auto_increment,
    steamid    varchar(17) not null,
    taken_on   date        not null,
    sin_tocar  int         not null,
    pendiente  int         not null,
    jugando    int         not null,
    pasado     int         not null,
    abandonado int         not null,
    sin_final  int         not null,
    minutes    bigint      not null,
    primary key (id),
    constraint uk_library_snapshot unique (steamid, taken_on)
);

-- Retos personales mensuales (#50): «pasar 3 juegos este mes», «jugar 20 horas», «reducir el backlog en 5».
-- «challenge_month» y no «month», que en H2 es palabra reservada. El progreso no se guarda: se calcula con las fotos diarias (library_snapshot). Un reto de cada tipo por mes.
create table challenge (
    id              bigint      not null auto_increment,
    steamid         varchar(17) not null,
    challenge_month char(7) not null,
    kind            varchar(20) not null,
    target          int         not null,
    primary key (id),
    constraint uk_challenge unique (steamid, challenge_month, kind),
    constraint fk_challenge_profile foreign key (steamid) references profile (steamid) on delete cascade
);

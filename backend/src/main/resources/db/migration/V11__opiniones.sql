-- «Me gusta» y «No me interesa» de las recomendaciones (#47): lo que opinas de un juego, lo tengas o no.
-- opinion: 1 = me gusta, -1 = no me interesa. Quitar la opinión es borrar la fila.
-- Se borra con el perfil, como el resto de lo que guarda un usuario.
create table game_feedback (
    steamid varchar(17) not null,
    appid   bigint      not null,
    opinion int         not null,
    primary key (steamid, appid),
    constraint fk_game_feedback_profile foreign key (steamid) references profile (steamid) on delete cascade
);

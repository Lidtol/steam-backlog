-- Relaciona todo con su perfil: cada juego, estado, duelo y foto diaria pertenece a un profile (1:N).
-- Hasta ahora el steamid de esas tablas era un texto suelto y nada impedía guardar datos de un perfil inexistente.

-- Antes de crear las claves, se da de alta el perfil de cualquier steamid que ya tenga datos sin tenerlo
-- (library_at a null: su biblioteca no se ha descargado nunca y se pedirá a Steam cuando haga falta).
insert into profile (steamid)
select steamid from (
    select steamid from owned_game
    union select steamid from game_status
    union select steamid from duel
    union select steamid from library_snapshot
) huerfanos
where steamid not in (select steamid from profile);

-- ON DELETE CASCADE: si se borra un perfil, se borran con él sus datos.
alter table owned_game
    add constraint fk_owned_game_profile foreign key (steamid) references profile (steamid) on delete cascade;
alter table game_status
    add constraint fk_game_status_profile foreign key (steamid) references profile (steamid) on delete cascade;
alter table duel
    add constraint fk_duel_profile foreign key (steamid) references profile (steamid) on delete cascade;
alter table library_snapshot
    add constraint fk_library_snapshot_profile foreign key (steamid) references profile (steamid) on delete cascade;

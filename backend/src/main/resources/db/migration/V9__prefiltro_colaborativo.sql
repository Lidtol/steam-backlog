-- Prefiltro del colaborativo: en vez de cargar todas las bibliotecas en cada recomendación, la base de datos busca
-- los perfiles que han jugado (minutes > 0) al menos k de mis juegos. Con (appid, minutes, steamid) esa consulta, y
-- la que cuenta cuántos perfiles tienen cada juego (para el IDF), se resuelven sin leer la tabla.
create index idx_owned_game_played on owned_game (appid, minutes, steamid);

-- El índice de V1 solo por appid queda cubierto por el nuevo (empieza por appid).
drop index idx_owned_game_appid on owned_game;

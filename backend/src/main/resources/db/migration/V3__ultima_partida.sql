-- Cuándo se jugó cada juego por última vez (rtime_last_played de Steam), en segundos desde 1970. 0 si nunca.
-- Las bibliotecas ya guardadas lo tendrán a 0 hasta que se vuelvan a descargar.
alter table owned_game add column last_played bigint not null default 0;

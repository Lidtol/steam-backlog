import { Game } from './api';

// Constantes y funciones puras sobre los juegos (estados, órdenes de la tabla y textos de tiempo). Sin Angular: se
// prueban sin TestBed y las usan el store y las pantallas por igual.

export const STATUS = {
  sin_tocar: 'Sin tocar',
  pendiente: 'Pendiente',
  jugando: 'Jugando',
  pasado: 'Pasado',
  abandonado: 'Abandonado',
  sin_final: 'Sin final',
} as const;
export type Status = keyof typeof STATUS;
export const STATUSES = Object.entries(STATUS) as [Status, string][];

/** Los juegos que tiene sentido proponer para pasarse ahora. */
export const CANDIDATE: Status[] = ['sin_tocar', 'pendiente', 'jugando'];

/** Órdenes de la tabla, con el texto del desplegable. El primero es el de siempre. */
export const SORTS = {
  horas: 'Más horas',
  horas_asc: 'Menos horas',
  nombre: 'Nombre',
  reciente: 'Jugado hace menos',
  logros: 'Más logros conseguidos',
  corto: 'Más cortos',
  largo: 'Más largos',
  estado: 'Estado',
} as const;
export type Sort = keyof typeof SORTS;
export const SORT_OPTIONS = Object.entries(SORTS) as [Sort, string][];

/**
 * Orden de los estados al ordenar por estado: primero lo que ya has acabado y lo que tienes entre manos, y al final lo
 * que no se va a acabar. No es el de {@link STATUS}, que sigue la vida de un juego (del «sin tocar» al «pasado»).
 */
const STATUS_ORDER: Status[] = ['pasado', 'jugando', 'pendiente', 'sin_tocar', 'abandonado', 'sin_final'];

/** Lo que hace falta de cada juego para ordenar y que no está en {@link Game}: lo calcula el store. */
export interface SortInfo {
  status: Status;
  ach: { unlocked: number; total: number } | null;
  /** Horas que dura (estimación del servidor), o null si no se sabe. */
  duration: number | null;
}

const byName = new Intl.Collator('es', { sensitivity: 'base', numeric: true }).compare;

/**
 * Valor por el que se ordena cada juego (de menor a mayor) o null si no lo tiene. Los que no lo tienen (nunca jugados,
 * sin logros, sin duración estimada) van siempre al final, en los dos sentidos: un hueco no es ni lo primero ni lo
 * último de nada.
 */
const KEYS: Record<Exclude<Sort, 'nombre'>, (g: Game, i: SortInfo) => number | null> = {
  horas: (g) => -g.minutes,
  horas_asc: (g) => g.minutes,
  reciente: (g) => (g.lastPlayed ? -g.lastPlayed : null),
  // Porcentaje y no número de logros: 63/63 está más completo que 40/80
  logros: (_, i) => (i.ach?.total ? -i.ach.unlocked / i.ach.total : null),
  corto: (_, i) => i.duration,
  largo: (_, i) => (i.duration === null ? null : -i.duration),
  estado: (_, i) => STATUS_ORDER.indexOf(i.status),
};

/**
 * Copia ordenada de `games`. A igualdad, por nombre, para que el orden no cambie al recalcular la tabla; por estado,
 * antes los más jugados de cada uno.
 */
export function sortGames(games: Game[], sort: Sort, info: (g: Game) => SortInfo): Game[] {
  if (sort === 'nombre') return [...games].sort((a, b) => byName(a.name, b.name));
  const key = KEYS[sort];
  return games
    .map((g) => ({ g, k: key(g, info(g)) })) // cada clave se calcula una vez, no en cada comparación
    .sort((a, b) => {
      if (a.k !== b.k) {
        if (a.k === null) return 1;
        if (b.k === null) return -1;
        return a.k - b.k;
      }
      if (sort === 'estado' && a.g.minutes !== b.g.minutes) return b.g.minutes - a.g.minutes;
      return byName(a.g.name, b.g.name);
    })
    .map(({ g }) => g);
}

/** "menos de un minuto", "un minuto", "unos 11 min", "unas 2 h": es una estimación y se redondea. */
export function aboutTime(seconds: number): string {
  if (seconds < 60) return 'menos de un minuto';
  const minutes = Math.round(seconds / 60);
  if (minutes === 1) return 'un minuto';
  if (minutes < 90) return `unos ${minutes} min`;
  return `unas ${Math.round(minutes / 60)} h`;
}

/** Un juego "jugando" que no abres desde hace tantos días se sugiere como abandonado. */
export const STALE_DAYS = 180;
export const DAY = 86400;

/** "hoy", "hace 3 días", "hace 2 meses", "hace 4 años"; vacío si nunca. */
export function ago(lastPlayed: number | undefined, now = Date.now()): string {
  if (!lastPlayed) return '';
  const days = Math.floor((now / 1000 - lastPlayed) / DAY);
  if (days < 1) return 'hoy';
  if (days < 2) return 'ayer';
  if (days < 45) return `hace ${days} días`;
  if (days < 365) return `hace ${Math.round(days / 30.4)} meses`;
  const years = Math.floor(days / 365);
  return years === 1 ? 'hace 1 año' : `hace ${years} años`;
}

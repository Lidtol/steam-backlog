import { Injectable, computed, inject, signal } from '@angular/core';
import { Api, Game, StoreInfo } from './api';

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

export interface Achievements {
  total: number;
  achieved: number;
  minutes: number; // minutos jugados cuando se consultaron, para saber si hay que volver a consultar
}

/** Juegos más jugados de los que se piden etiquetas aunque no sean candidatos: con ellos se calcula tu perfil. */
export const PROFILE_GAMES = 30;

/**
 * Lo que se guarda en localStorage para cada usuario de Steam. `status` y `duels` viven en el servidor (MySQL):
 * aquí son una copia para arrancar al instante y no perder nada si el servidor no responde.
 */
export interface Saved {
  status: Record<number, Status>;
  ach: Record<number, Achievements>;
  store: Record<number, StoreInfo>;
  tags: Record<number, string[]>;
  duels: Record<string, number>;
  queue: number[];
  queueTag: string;
}

/** Última respuesta de la API para el perfil cargado, guardada en localStorage como caché. */
interface LastLoad {
  q: string;
  steamid: string;
  games: Game[];
  at: number;
}
const LAST = 'sb:last';

/** Estados y duelos tal como los guarda el servidor. */
interface ServerState {
  status: Record<number, Status>;
  duels: Record<string, number>;
}

const empty = (): Saved => ({
  status: {},
  ach: {},
  store: {},
  tags: {},
  duels: {},
  queue: [],
  queueTag: '',
});

/** Estado de la biblioteca cargada y lo que el usuario ha ido guardando sobre ella. */
@Injectable({ providedIn: 'root' })
export class Backlog {
  private readonly api = inject(Api);

  readonly games = signal<Game[]>([]);
  steamid = '';

  // `saved` puede ser grande (duelos, logros de cientos de juegos), así que se modifica en el sitio en vez de
  // copiarlo. Cada cambio se anuncia subiendo `version`, y todo lo que depende de `saved` la lee.
  saved: Saved = empty();
  readonly version = signal(0);

  readonly counts = computed(() => {
    this.version();
    const counts = Object.fromEntries(STATUSES.map(([k]) => [k, 0])) as Record<Status, number>;
    this.games().forEach((g) => counts[this.statusOf(g)]++);
    return counts;
  });

  /** Texto con el que se cargó el perfil y cuándo respondió la API por última vez (null si nunca). */
  lastQuery = '';
  readonly loadedAt = signal<number | null>(null);

  /** Error al guardar en el servidor (vacío si todo va bien). */
  readonly syncError = signal('');

  constructor() {
    this.restore();
  }

  async load(q: string) {
    const { steamid } = await this.api.get<{ steamid: string }>('/api/resolve', { q });
    const games = await this.api.get<Game[]>('/api/games', { steamid });
    const last: LastLoad = { q, steamid, games, at: Date.now() };
    try {
      localStorage.setItem(LAST, JSON.stringify(last));
    } catch {
      // sin espacio o almacenamiento bloqueado: se usa igual, solo que no sobrevivirá a la recarga
    }
    this.apply(last);
  }

  /** Recupera la última biblioteca descargada, para no perderla al recargar la página. */
  private restore() {
    try {
      const last = JSON.parse(localStorage.getItem(LAST) || 'null') as LastLoad | null;
      if (last?.steamid && Array.isArray(last.games)) this.apply(last);
    } catch {
      // caché corrupta o inaccesible: se empieza de cero
    }
  }

  private apply({ q, steamid, games, at }: LastLoad) {
    this.steamid = steamid;
    this.lastQuery = q;
    this.saved = { ...empty(), ...JSON.parse(localStorage.getItem(`sb:${steamid}`) || '{}') };
    this.games.set([...games].sort((a, b) => b.minutes - a.minutes));
    this.loadedAt.set(at);
    this.version.update((v) => v + 1);
    void this.sync();
  }

  /**
   * Sube al servidor lo que solo esté en este navegador (lo guardado antes de existir la base de datos, o cambios
   * que no llegaron) y se queda con lo que devuelve, que manda en caso de conflicto.
   */
  async sync() {
    const steamid = this.steamid;
    try {
      const server = await this.api.post<ServerState>(
        '/api/state',
        { status: this.saved.status, duels: this.saved.duels },
        { steamid },
      );
      if (steamid !== this.steamid) return; // mientras tanto se cargó otro perfil
      this.saved.status = server.status;
      this.saved.duels = server.duels;
      this.syncError.set('');
      this.persist();
    } catch (err) {
      this.syncError.set(`No se ha podido sincronizar con el servidor: ${(err as Error).message}`);
    }
  }

  /** Guarda en el servidor; si falla, el cambio queda en localStorage y se reintenta en la próxima sincronización. */
  private async save(write: Promise<unknown>) {
    try {
      await write;
      this.syncError.set('');
    } catch (err) {
      this.syncError.set(`No se ha podido guardar en el servidor: ${(err as Error).message}`);
    }
  }

  persist() {
    localStorage.setItem(`sb:${this.steamid}`, JSON.stringify(this.saved));
    this.version.update((v) => v + 1);
  }

  /** Estado manual si existe; si no, se deduce de horas y logros. */
  statusOf(g: Game): Status {
    const manual = this.saved.status[g.appid];
    if (manual) return manual;
    const a = this.saved.ach[g.appid];
    if (a && a.total > 0 && a.achieved === a.total && !this.saved.store[g.appid]?.endless)
      return 'pasado';
    return g.minutes === 0 ? 'sin_tocar' : 'pendiente';
  }

  candidates() {
    return this.games().filter((g) => CANDIDATE.includes(this.statusOf(g)));
  }

  setStatus(appid: number, status: Status) {
    this.saved.status[appid] = status;
    this.persist();
    void this.save(this.api.put('/api/status', { status }, { steamid: this.steamid, appid }));
  }

  /** Quita el estado elegido a mano: vuelve a deducirse por horas y logros. */
  clearStatus(appid: number) {
    delete this.saved.status[appid];
    this.persist();
    void this.save(this.api.put('/api/status', { status: '' }, { steamid: this.steamid, appid }));
  }

  /** Juegos con horas cuyo estado aún no has confirmado (el deducido no cuenta), de más a menos jugado. */
  toReview() {
    return this.games().filter((g) => g.minutes > 0 && !this.saved.status[g.appid]);
  }

  /** Guarda la respuesta a un duelo ya anotada en `saved.duels`. */
  recordDuel(a: number, b: number, winner: number) {
    this.persist();
    void this.save(this.api.post('/api/duels', { a, b, winner }, { steamid: this.steamid }));
  }

  /**
   * Juegos de los que hacen falta etiquetas: tus más jugados (para saber qué te gusta) y los candidatos (para
   * recomendarlos).
   */
  tagTargets() {
    const candidates = this.candidates();
    const played = this.games()
      .filter((g) => g.minutes > 0 && !candidates.includes(g))
      .slice(0, PROFILE_GAMES); // games() ya está ordenado por horas
    return [...played, ...candidates];
  }

  dismissSuggestion(appid: number) {
    this.saved.store[appid] = { ...this.saved.store[appid], endless: false };
    this.persist();
  }

  /**
   * Consulta logros de los juegos con horas, 4 peticiones a la vez. Se vuelven a consultar los que
   * se han jugado desde la última consulta (se guardan los minutos de ese momento).
   */
  async checkAchievements(progress: (msg: string) => void) {
    const todo = this.games().filter(
      (g) => g.minutes > 0 && this.saved.ach[g.appid]?.minutes !== g.minutes,
    );
    const total = todo.length;
    let done = 0;
    let error: Error | null = null;
    const worker = async () => {
      while (todo.length && !error) {
        const g = todo.pop()!;
        try {
          const a = await this.api.get<{ total: number; achieved: number }>('/api/achievements', {
            steamid: this.steamid,
            appid: g.appid,
          });
          this.saved.ach[g.appid] = { total: a.total, achieved: a.achieved, minutes: g.minutes };
          this.persist();
          progress(`Logros: ${++done}/${total}`);
        } catch (err) {
          error ??= err as Error; // los demás terminan su petición en curso y paran
        }
      }
    };
    await Promise.all([worker(), worker(), worker(), worker()]);
    progress(
      error
        ? `Detenido en ${done}/${total}: ${(error as Error).message}. Lo ya consultado se ha guardado.`
        : `Listo: logros de ${done} juegos consultados.`,
    );
  }

  /** Consulta la tienda de Steam (límite aproximado de 200 peticiones cada 5 min): una a una y parando si Steam limita. */
  async detectEndless(progress: (msg: string) => void) {
    const todo = this.games().filter((g) => !this.saved.store[g.appid]); // primero los más jugados
    await this.storeLoop(todo, 'Tienda', progress, async (g) => {
      this.saved.store[g.appid] = await this.api.store<StoreInfo>(
        '/api/storeinfo',
        { appid: g.appid },
        progress,
      );
    });
    if (!todo.length) {
      const n = this.games().filter((g) => this.saved.store[g.appid]?.endless).length;
      progress(`Listo: ${n} sugerencias.`);
    }
  }

  /** Etiquetas de la tienda (ver `tagTargets`): una a una, parando si Steam limita las peticiones. */
  async loadTags(progress: (msg: string) => void) {
    const todo = this.tagTargets().filter((g) => !this.saved.tags[g.appid]);
    await this.storeLoop(todo, 'Etiquetas', progress, async (g) => {
      const { tags } = await this.api.store<{ tags: string[] }>(
        '/api/tags',
        { appid: g.appid },
        progress,
      );
      this.saved.tags[g.appid] = tags;
    });
    if (!todo.length) progress('');
  }

  private async storeLoop(
    todo: Game[],
    label: string,
    progress: (msg: string) => void,
    fetch: (g: Game) => Promise<void>,
  ) {
    const total = todo.length;
    let done = 0;
    try {
      while (todo.length) {
        await fetch(todo[0]);
        todo.shift();
        this.persist();
        progress(`${label}: ${++done}/${total}`);
      }
    } catch (err) {
      progress(
        `Detenido en ${done}/${total}: ${(err as Error).message}. Lo ya consultado se ha guardado.`,
      );
    }
  }
}

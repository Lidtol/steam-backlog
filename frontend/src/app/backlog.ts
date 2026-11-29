import { Injectable, OnDestroy, computed, inject, signal } from '@angular/core';
import {
  Api,
  ApiError,
  Duration,
  Enrichment,
  Game,
  GameState,
  Known,
  LibraryStatus,
  StoreInfo,
} from './api';
import { Auth } from './auth';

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

/** Lo que hace falta de cada juego para ordenar y que no está en {@link Game}: lo calcula {@link Backlog}. */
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

/** Cada cuánto se pregunta al servidor cómo va el enriquecimiento mientras queden juegos pendientes. */
export const ENRICHMENT_POLL_MS = 5000;

/** Desde cuándo se mide el ritmo del enriquecimiento y cuántos juegos llevaba acabados el servidor entonces. */
export interface Sample {
  at: number;
  done: number;
}

/**
 * Segundos que faltan para acabar `pending` juegos, al ritmo al que el servidor los ha ido acabando desde `start`.
 * Se mide en vez de suponerlo: así cuentan las pausas cuando Steam limita, los juegos de otros que vayan delante y el
 * Steam falso del modo offline, que es mucho más rápido. Null si desde entonces no ha acabado ninguno.
 */
export function remainingSeconds(start: Sample, now: number, done: number, pending: number): number | null {
  const finished = done - start.done;
  const seconds = (now - start.at) / 1000;
  if (finished <= 0 || seconds <= 0) return null;
  return (pending * seconds) / finished;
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
const DAY = 86400;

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

/**
 * Lo que se guarda en localStorage para cada usuario de Steam. `status`, `duels` y `dismissed` viven en el servidor
 * (MySQL), y `store`, `tags` y `states` los rellena el servidor en segundo plano: aquí son una copia para arrancar al
 * instante y no perder nada si el servidor no responde.
 */
export interface Saved {
  status: Record<number, Status>;
  /** Estado que deduce el servidor por horas y logros (sin el manual) y los logros de cada juego. */
  states: Record<number, GameState>;
  store: Record<number, StoreInfo>;
  tags: Record<number, string[]>;
  /** Sugerencias de "juego sin final" descartadas: lo que diga el servidor ya no las vuelve a sacar. */
  dismissed: Record<number, true>;
  duels: Record<string, number>;
  queue: number[];
  queueTag: string;
  /** Sugerencias de "¿lo has abandonado?" descartadas: appid → lastPlayed de cuando se descartó. */
  stale: Record<number, number>;
}

/** Última respuesta de la API para el perfil cargado, guardada en localStorage como caché. */
interface LastLoad {
  q: string;
  steamid: string;
  games: Game[];
  at: number;
}
const LAST = 'sb:last';

/** Estados, duelos y sugerencias de "sin final" descartadas, tal como los guarda el servidor. */
interface ServerState {
  status: Record<number, Status>;
  duels: Record<string, number>;
  dismissed?: number[];
}

const empty = (): Saved => ({
  status: {},
  states: {},
  store: {},
  tags: {},
  dismissed: {},
  duels: {},
  queue: [],
  queueTag: '',
  stale: {},
});

/** Estado de la biblioteca cargada y lo que el usuario ha ido guardando sobre ella. */
@Injectable({ providedIn: 'root' })
export class Backlog implements OnDestroy {
  private readonly api = inject(Api);
  private readonly auth = inject(Auth);

  readonly games = signal<Game[]>([]);
  private readonly id = signal('');
  /** SteamID de la biblioteca cargada (puede no ser la del usuario con sesión). */
  get steamid() {
    return this.id();
  }

  /**
   * Solo se puede cambiar (y guardar en el servidor) la biblioteca propia: la del usuario con sesión iniciada. Las
   * demás se ven en modo lectura.
   */
  readonly editable = computed(() => !!this.id() && this.auth.steamid() === this.id());

  /** Duración estimada de los juegos de la biblioteca cargada (appid → horas). */
  readonly durations = signal<Record<number, Duration>>({});
  private snapshotTimer: ReturnType<typeof setTimeout> | undefined;

  /**
   * Cómo va el servidor rellenando etiquetas y datos de la tienda de tu biblioteca (null si no se sabe o la
   * biblioteca no es la tuya).
   */
  readonly enrichment = signal<Enrichment | null>(null);
  /** Segundos que faltan para completar los datos de la tienda, al ritmo medido (null si aún no se sabe). */
  readonly enrichmentEta = signal<number | null>(null);
  private enrichmentStart: Sample | null = null;
  private enrichmentTimer: ReturnType<typeof setTimeout> | undefined;
  private statesTimer: ReturnType<typeof setTimeout> | undefined;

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

  ngOnDestroy() {
    clearTimeout(this.snapshotTimer);
    clearTimeout(this.enrichmentTimer);
    clearTimeout(this.statesTimer);
  }

  /**
   * Hay una biblioteca descargándose de Steam. Está aquí y no en una pantalla porque la tuya la carga la app al
   * entrar, y tanto la biblioteca como qué jugar o las estadísticas tienen que poder decir «cargando».
   */
  readonly loading = signal(false);

  async load(q: string) {
    this.loading.set(true);
    try {
      const { steamid } = await this.api.get<{ steamid: string }>('/api/resolve', { q });
      const games = await this.api.get<Game[]>('/api/games', { steamid });
      const last: LastLoad = { q, steamid, games, at: Date.now() };
      try {
        localStorage.setItem(LAST, JSON.stringify(last));
      } catch {
        // sin espacio o almacenamiento bloqueado: se usa igual, solo que no sobrevivirá a la recarga
      }
      this.apply(last);
    } finally {
      this.loading.set(false);
    }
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
    clearTimeout(this.enrichmentTimer);
    clearTimeout(this.statesTimer);
    this.enrichment.set(null);
    this.enrichmentEta.set(null);
    this.enrichmentStart = null; // el ritmo de otra biblioteca no vale para esta
    this.id.set(steamid);
    this.durations.set({});
    this.lastQuery = q;
    const { ach: _oldAchievements, ...cache } = JSON.parse(
      localStorage.getItem(`sb:${steamid}`) || '{}',
    );
    // `ach` eran los logros que consultaba antes el navegador: ahora los consulta el servidor y no se suben
    this.saved = { ...empty(), ...cache };
    this.games.set([...games].sort((a, b) => b.minutes - a.minutes));
    this.loadedAt.set(at);
    this.version.update((v) => v + 1);
    void this.loadStates();
    void this.syncWhenReady();
  }

  /** Sincroniza en cuanto se sepa si hay sesión, y solo si la biblioteca es la tuya. */
  private async syncWhenReady() {
    await this.auth.ready;
    if (!this.editable()) return;
    await this.sync();
    await this.watchEnrichment();
  }

  /**
   * Pregunta al servidor cómo va el enriquecimiento y, mientras queden juegos pendientes, vuelve a preguntar cada
   * {@link ENRICHMENT_POLL_MS} ms. Cuando hay juegos nuevos con datos, descarga las etiquetas y los juegos sin final:
   * al cambiar `version`, el selector y la tabla se recalculan solos.
   */
  async watchEnrichment() {
    clearTimeout(this.enrichmentTimer);
    const steamid = this.steamid;
    if (!this.editable()) return;
    let progress: Enrichment | null = null;
    try {
      progress = await this.api.get<Enrichment>('/api/library/enrichment');
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) return; // la sesión ha caducado: no tiene sentido seguir
      // cualquier otro fallo puede ser puntual: se vuelve a intentar en la próxima consulta
    }
    if (steamid !== this.steamid) return; // mientras tanto se cargó otro perfil
    if (progress) {
      const before = this.enrichment();
      this.enrichment.set(progress);
      this.estimate(progress);
      if (!before || before.done !== progress.done || before.failed !== progress.failed) {
        await this.loadCatalog();
        // con la ficha de la tienda el servidor sabe qué juegos no tienen final: puede cambiar algún estado
        if (before) void this.loadStates();
      }
    }
    if (!progress || progress.pending > 0) {
      this.enrichmentTimer = setTimeout(() => void this.watchEnrichment(), ENRICHMENT_POLL_MS);
    }
  }

  /**
   * Actualiza el tiempo que falta. La primera respuesta solo sirve de punto de partida. Si hay menos acabados que al
   * empezar (al recargar la biblioteca, el servidor vuelve a poner en cola los datos antiguos), se empieza a medir
   * otra vez.
   */
  private estimate({ pending, done, failed }: Enrichment) {
    const finished = done + failed; // un fallido también ha salido de la cola
    const now = Date.now();
    if (pending === 0) this.enrichmentStart = null;
    else if (!this.enrichmentStart || finished < this.enrichmentStart.done)
      this.enrichmentStart = { at: now, done: finished };
    this.enrichmentEta.set(
      this.enrichmentStart && remainingSeconds(this.enrichmentStart, now, finished, pending),
    );
  }

  /** Etiquetas y juegos sin final de tu biblioteca, según lo que el servidor ya ha leído de la tienda. */
  private async loadCatalog() {
    const steamid = this.steamid;
    try {
      const known = await this.api.get<Record<number, Known>>('/api/library/catalog');
      if (steamid !== this.steamid) return;
      this.saved.tags = {};
      this.saved.store = {};
      for (const [appid, k] of Object.entries(known)) {
        if (k.tags.length) this.saved.tags[+appid] = k.tags;
        if (k.store) this.saved.store[+appid] = k.store;
      }
      this.persist();
    } catch {
      // se queda con lo que ya tenía; se reintenta cuando el progreso vuelva a cambiar
    }
  }

  /**
   * Estado de cada juego según el servidor (horas y logros, que consulta él en segundo plano) y sus logros. Vale para
   * cualquier biblioteca, también la de un amigo. Mientras queden logros por consultar, vuelve a preguntar cada
   * {@link ENRICHMENT_POLL_MS} ms.
   */
  async loadStates() {
    clearTimeout(this.statesTimer);
    const steamid = this.steamid;
    if (!steamid) return;
    let pending = 1;
    try {
      const res = await this.api.get<LibraryStatus>('/api/games/status', { steamid });
      if (steamid !== this.steamid) return; // mientras tanto se cargó otro perfil
      pending = res.pending;
      if (JSON.stringify(res.games) !== JSON.stringify(this.saved.states)) {
        this.saved.states = res.games;
        this.persist();
        this.scheduleSnapshot(); // los logros pueden haber cambiado cuántos llevas pasados
      }
    } catch {
      // se queda con lo que tenía en caché y lo vuelve a intentar
    }
    if (pending > 0)
      this.statesTimer = setTimeout(() => void this.loadStates(), ENRICHMENT_POLL_MS);
  }

  /** Duraciones estimadas por el servidor (datos públicos: valen para cualquier biblioteca). */
  async loadDurations() {
    const steamid = this.steamid;
    try {
      const d = await this.api.get<Record<number, Duration>>('/api/durations', { steamid });
      if (steamid === this.steamid) this.durations.set(d);
    } catch {
      // sin duraciones la app funciona igual
    }
  }

  /**
   * Sube al servidor lo que solo esté en este navegador (lo guardado antes de existir la base de datos, o cambios
   * que no llegaron) y se queda con lo que devuelve, que manda en caso de conflicto.
   */
  async sync() {
    const steamid = this.steamid;
    if (!this.editable()) return;
    try {
      const server = await this.api.post<ServerState>('/api/state', {
        status: this.saved.status,
        duels: this.saved.duels,
        dismissed: Object.keys(this.saved.dismissed).map(Number),
      });
      if (steamid !== this.steamid) return; // mientras tanto se cargó otro perfil
      this.saved.status = server.status;
      this.saved.duels = server.duels;
      if (server.dismissed) {
        this.saved.dismissed = Object.fromEntries(server.dismissed.map((appid) => [appid, true]));
      }
      this.syncError.set('');
      this.persist();
      this.scheduleSnapshot();
    } catch (err) {
      this.syncError.set(`No se ha podido sincronizar con el servidor: ${(err as Error).message}`);
    }
  }

  /**
   * Pide al servidor que guarde la foto de hoy (juegos por estado) para el historial, agrupando cambios seguidos. Los
   * números los cuenta el servidor con los mismos estados que se ven aquí.
   */
  scheduleSnapshot(delay = 2000) {
    clearTimeout(this.snapshotTimer);
    this.snapshotTimer = setTimeout(() => void this.saveSnapshot(), delay);
  }

  async saveSnapshot() {
    if (!this.editable() || !this.games().length) return;
    try {
      await this.api.put('/api/stats/today', null);
    } catch {
      // el historial no es crítico: ya se guardará con el próximo cambio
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
    try {
      localStorage.setItem(`sb:${this.steamid}`, JSON.stringify(this.saved));
    } catch {
      // sin espacio o almacenamiento bloqueado: el cambio sigue en memoria y se guarda en el servidor
    }
    this.version.update((v) => v + 1);
  }

  /**
   * El estado elegido a mano, que siempre gana y se ve al instante al cambiarlo; si no hay, el que decide el servidor
   * (StatusResolver) por horas y logros. Solo mientras el servidor no ha respondido nunca se deduce por horas.
   */
  statusOf(g: Game): Status {
    const manual = this.saved.status[g.appid];
    if (manual) return manual;
    const server = this.saved.states[g.appid]?.status;
    if (server && server in STATUS) return server as Status;
    return g.minutes === 0 ? 'sin_tocar' : 'pendiente';
  }

  /** Logros conseguidos y totales del juego, si el servidor ya los ha consultado y tiene alguno. */
  achievements(appid: number): { unlocked: number; total: number } | null {
    const s = this.saved.states[appid];
    return s?.total !== undefined && s.unlocked !== undefined
      ? { unlocked: s.unlocked, total: s.total }
      : null;
  }

  candidates() {
    return this.games().filter((g) => CANDIDATE.includes(this.statusOf(g)));
  }

  setStatus(appid: number, status: Status) {
    if (!this.editable()) return;
    this.saved.status[appid] = status;
    this.persist();
    void this.save(this.api.put('/api/status', { status }, { appid }));
    this.scheduleSnapshot();
  }

  /** Quita el estado elegido a mano: vuelve a deducirse por horas y logros. */
  clearStatus(appid: number) {
    if (!this.editable()) return;
    delete this.saved.status[appid];
    this.persist();
    void this.save(this.api.put('/api/status', { status: '' }, { appid }));
    this.scheduleSnapshot();
  }

  /**
   * Juegos marcados como "jugando" que no abres desde hace más de {@link STALE_DAYS} días (y cuya sugerencia no
   * has descartado desde la última vez que lo jugaste).
   */
  isStale(g: Game, now = Date.now()) {
    if (this.saved.status[g.appid] !== 'jugando' || !g.lastPlayed) return false;
    if (this.saved.stale[g.appid] === g.lastPlayed) return false;
    return now / 1000 - g.lastPlayed > STALE_DAYS * DAY;
  }

  dismissStale(g: Game) {
    this.saved.stale[g.appid] = g.lastPlayed ?? 0;
    this.persist();
  }

  /** Juegos con horas cuyo estado aún no has confirmado (el deducido no cuenta), de más a menos jugado. */
  toReview() {
    return this.games().filter((g) => g.minutes > 0 && !this.saved.status[g.appid]);
  }

  /** Guarda la respuesta a un duelo ya anotada en `saved.duels`. */
  recordDuel(a: number, b: number, winner: number) {
    this.persist();
    if (this.editable()) void this.save(this.api.post('/api/duels', { a, b, winner }));
  }

  /** Si parece un juego sin final (MMO, solo multijugador...) y no has descartado la sugerencia. */
  endless(appid: number): StoreInfo | null {
    const store = this.saved.store[appid];
    return store?.endless && !this.saved.dismissed[appid] ? store : null;
  }

  /** "Sí que tiene final": se guarda en el servidor porque cambia el estado (con todos los logros, cuenta como pasado). */
  dismissSuggestion(appid: number) {
    this.saved.dismissed[appid] = true;
    this.persist();
    if (!this.editable()) return;
    void this.save(this.api.put('/api/dismissed', null, { appid })).then(() => this.loadStates());
  }
}

import { Injectable, computed, inject, signal } from '@angular/core';
import { Duration, Game, GameState, StoreInfo } from './api';
import { Auth } from './auth';
import { CANDIDATE, DAY, STALE_DAYS, STATUS, STATUSES, Status } from './games';

/**
 * Lo que se guarda en localStorage para cada usuario de Steam (`sb:<steamid>`). `status`, `duels` y `dismissed`
 * viven en el servidor (MySQL), y `store`, `tags` y `states` los rellena el servidor en segundo plano: aquí son una
 * copia para arrancar al instante y no perder nada si el servidor no responde. Las claves no se pueden cambiar sin
 * perder la caché de quien ya usa la app.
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

export const emptySaved = (): Saved => ({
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

/** Una biblioteca descargada: con qué texto se buscó, de quién es, sus juegos y cuándo respondió la API. */
export interface LoadedLibrary {
  q: string;
  steamid: string;
  games: Game[];
  at: number;
}

/**
 * Estado de la biblioteca cargada, en signals, y las preguntas que se le hacen (qué estado tiene un juego, cuántos
 * hay de cada uno...). No habla con el servidor ni con localStorage: eso lo hacen SyncService y EnrichmentWatcher.
 *
 * Cada dato es una signal con un objeto que no se modifica: para cambiarlo se pone uno nuevo. Así cada `computed`
 * se recalcula solo cuando cambia lo que lee, y nadie puede cambiar el estado sin que se entere quien depende de él.
 */
@Injectable({ providedIn: 'root' })
export class LibraryStore {
  private readonly auth = inject(Auth);

  /** SteamID de la biblioteca cargada (puede no ser la del usuario con sesión). */
  readonly steamid = signal('');
  /** Texto con el que se cargó el perfil. */
  readonly lastQuery = signal('');
  readonly games = signal<Game[]>([]);
  /** Cuándo respondió la API por última vez (null si nunca). */
  readonly loadedAt = signal<number | null>(null);
  /**
   * Hay una biblioteca descargándose de Steam. Está aquí y no en una pantalla porque la tuya la carga la app al
   * entrar, y tanto la biblioteca como qué jugar o las estadísticas tienen que poder decir «cargando».
   */
  readonly loading = signal(false);
  /** Duración estimada de los juegos de la biblioteca cargada (appid → horas). */
  readonly durations = signal<Record<number, Duration>>({});

  /** Estado elegido a mano. */
  readonly status = signal<Saved['status']>({});
  readonly states = signal<Saved['states']>({});
  /** Datos de la tienda (sin final, motivo). Se llama así y no `store` para no confundirlo con este servicio. */
  readonly storeInfo = signal<Saved['store']>({});
  readonly tags = signal<Saved['tags']>({});
  readonly dismissed = signal<Saved['dismissed']>({});
  readonly duels = signal<Saved['duels']>({});
  /** Cola que sale de los duelos de «¿qué juego hoy?» y la etiqueta con la que se hizo. */
  readonly queue = signal<number[]>([]);
  readonly queueTag = signal('');
  readonly stale = signal<Saved['stale']>({});

  /** Todo lo que se guarda en el navegador, con las claves de siempre. */
  readonly saved = computed<Saved>(() => ({
    status: this.status(),
    states: this.states(),
    store: this.storeInfo(),
    tags: this.tags(),
    dismissed: this.dismissed(),
    duels: this.duels(),
    queue: this.queue(),
    queueTag: this.queueTag(),
    stale: this.stale(),
  }));

  /**
   * Solo se puede cambiar (y guardar en el servidor) la biblioteca propia: la del usuario con sesión iniciada. Las
   * demás se ven en modo lectura.
   */
  readonly editable = computed(() => !!this.steamid() && this.auth.steamid() === this.steamid());

  readonly counts = computed(() => {
    const counts = Object.fromEntries(STATUSES.map(([k]) => [k, 0])) as Record<Status, number>;
    this.games().forEach((g) => counts[this.statusOf(g)]++);
    return counts;
  });

  /** Los juegos que tiene sentido proponer para pasarse ahora. */
  readonly candidates = computed(() =>
    this.games().filter((g) => CANDIDATE.includes(this.statusOf(g))),
  );

  /** Juegos con horas cuyo estado aún no has confirmado (el deducido no cuenta), de más a menos jugado. */
  readonly toReview = computed(() => {
    const manual = this.status();
    return this.games().filter((g) => g.minutes > 0 && !manual[g.appid]);
  });

  /**
   * Pone otra biblioteca con lo que hubiera guardado de ella. Todo a la vez: así nada llega a ver los juegos de una
   * con los estados de otra.
   */
  open({ q, steamid, games, at }: LoadedLibrary, saved: Saved) {
    this.steamid.set(steamid);
    this.lastQuery.set(q);
    this.games.set([...games].sort((a, b) => b.minutes - a.minutes));
    this.loadedAt.set(at);
    this.durations.set({});
    this.status.set(saved.status);
    this.states.set(saved.states);
    this.storeInfo.set(saved.store);
    this.tags.set(saved.tags);
    this.dismissed.set(saved.dismissed);
    this.duels.set(saved.duels);
    this.queue.set(saved.queue);
    this.queueTag.set(saved.queueTag);
    this.stale.set(saved.stale);
  }

  /**
   * El estado elegido a mano, que siempre gana y se ve al instante al cambiarlo; si no hay, el que decide el servidor
   * (StatusResolver) por horas y logros. Solo mientras el servidor no ha respondido nunca se deduce por horas.
   */
  statusOf(g: Game): Status {
    const manual = this.status()[g.appid];
    if (manual) return manual;
    const server = this.states()[g.appid]?.status;
    if (server && server in STATUS) return server as Status;
    return g.minutes === 0 ? 'sin_tocar' : 'pendiente';
  }

  /** Logros conseguidos y totales del juego, si el servidor ya los ha consultado y tiene alguno. */
  achievements(appid: number): { unlocked: number; total: number } | null {
    const s = this.states()[appid];
    return s?.total !== undefined && s.unlocked !== undefined
      ? { unlocked: s.unlocked, total: s.total }
      : null;
  }

  /** Si parece un juego sin final (MMO, solo multijugador...) y no has descartado la sugerencia. */
  endless(appid: number): StoreInfo | null {
    const store = this.storeInfo()[appid];
    return store?.endless && !this.dismissed()[appid] ? store : null;
  }

  /**
   * Juegos marcados como "jugando" que no abres desde hace más de {@link STALE_DAYS} días (y cuya sugerencia no
   * has descartado desde la última vez que lo jugaste).
   */
  isStale(g: Game, now = Date.now()) {
    if (this.status()[g.appid] !== 'jugando' || !g.lastPlayed) return false;
    if (this.stale()[g.appid] === g.lastPlayed) return false;
    return now / 1000 - g.lastPlayed > STALE_DAYS * DAY;
  }

  /** "No, sigo con él": solo se guarda en este navegador, no cambia ningún estado. */
  dismissStale(g: Game) {
    this.stale.update((s) => ({ ...s, [g.appid]: g.lastPlayed ?? 0 }));
  }
}

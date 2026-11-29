import { Injectable, OnDestroy, inject, signal } from '@angular/core';
import { Api, ApiError, Enrichment, Known, LibraryStatus, StoreInfo } from './api';
import { LibraryStore } from './library-store';
import { Snapshots } from './snapshots';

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

/**
 * Va preguntando al servidor lo que completa en segundo plano (datos de la tienda y etiquetas, estados y logros) y lo
 * pone en el store. Solo lee: lo que cambias tú lo guarda SyncService.
 */
@Injectable({ providedIn: 'root' })
export class EnrichmentWatcher implements OnDestroy {
  private readonly api = inject(Api);
  private readonly store = inject(LibraryStore);
  private readonly snapshots = inject(Snapshots);

  /**
   * Cómo va el servidor rellenando etiquetas y datos de la tienda de tu biblioteca (null si no se sabe o la
   * biblioteca no es la tuya).
   */
  readonly enrichment = signal<Enrichment | null>(null);
  /** Segundos que faltan para completar los datos de la tienda, al ritmo medido (null si aún no se sabe). */
  readonly eta = signal<number | null>(null);
  private start: Sample | null = null;
  private enrichmentTimer: ReturnType<typeof setTimeout> | undefined;
  private statesTimer: ReturnType<typeof setTimeout> | undefined;

  ngOnDestroy() {
    this.reset();
  }

  /** Deja de preguntar y olvida el progreso: se ha cargado otra biblioteca y el ritmo de una no vale para otra. */
  reset() {
    clearTimeout(this.enrichmentTimer);
    clearTimeout(this.statesTimer);
    this.enrichment.set(null);
    this.eta.set(null);
    this.start = null;
  }

  /**
   * Pregunta al servidor cómo va el enriquecimiento y, mientras queden juegos pendientes, vuelve a preguntar cada
   * {@link ENRICHMENT_POLL_MS} ms. Cuando hay juegos nuevos con datos, descarga las etiquetas y los juegos sin final:
   * al cambiar sus signals, el selector y la tabla se recalculan solos.
   */
  async watch() {
    clearTimeout(this.enrichmentTimer);
    const steamid = this.store.steamid();
    if (!this.store.editable()) return;
    let progress: Enrichment | null = null;
    try {
      progress = await this.api.get<Enrichment>('/api/library/enrichment');
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) return; // la sesión ha caducado: no tiene sentido seguir
      // cualquier otro fallo puede ser puntual: se vuelve a intentar en la próxima consulta
    }
    if (steamid !== this.store.steamid()) return; // mientras tanto se cargó otro perfil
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
      this.enrichmentTimer = setTimeout(() => void this.watch(), ENRICHMENT_POLL_MS);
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
    if (pending === 0) this.start = null;
    else if (!this.start || finished < this.start.done) this.start = { at: now, done: finished };
    this.eta.set(this.start && remainingSeconds(this.start, now, finished, pending));
  }

  /** Etiquetas y juegos sin final de tu biblioteca, según lo que el servidor ya ha leído de la tienda. */
  private async loadCatalog() {
    const steamid = this.store.steamid();
    try {
      const known = await this.api.get<Record<number, Known>>('/api/library/catalog');
      if (steamid !== this.store.steamid()) return;
      const tags: Record<number, string[]> = {};
      const store: Record<number, StoreInfo> = {};
      for (const [appid, k] of Object.entries(known)) {
        if (k.tags.length) tags[+appid] = k.tags;
        if (k.store) store[+appid] = k.store;
      }
      this.store.tags.set(tags);
      this.store.storeInfo.set(store);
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
    const steamid = this.store.steamid();
    if (!steamid) return;
    let pending = 1;
    try {
      const res = await this.api.get<LibraryStatus>('/api/games/status', { steamid });
      if (steamid !== this.store.steamid()) return; // mientras tanto se cargó otro perfil
      pending = res.pending;
      // si no ha cambiado nada se deja el objeto de antes: así no se recalcula la tabla ni se vuelve a guardar
      if (JSON.stringify(res.games) !== JSON.stringify(this.store.states())) {
        this.store.states.set(res.games);
        this.snapshots.schedule(); // los logros pueden haber cambiado cuántos llevas pasados
      }
    } catch {
      // se queda con lo que tenía en caché y lo vuelve a intentar
    }
    if (pending > 0) this.statesTimer = setTimeout(() => void this.loadStates(), ENRICHMENT_POLL_MS);
  }
}

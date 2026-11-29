import { Injectable, inject } from '@angular/core';
import { Api, Duration, Game } from './api';
import { Auth } from './auth';
import { EnrichmentWatcher } from './enrichment';
import { LibraryStore, LoadedLibrary } from './library-store';
import { SyncService } from './sync';

/** Última respuesta de la API para el perfil cargado, guardada en localStorage como caché. */
const LAST = 'sb:last';

/**
 * Carga una biblioteca (de Steam o la última que se descargó en este navegador) y pone en marcha su sincronización
 * y su seguimiento. El estado lo guarda {@link LibraryStore}; aquí solo se decide qué biblioteca hay y cuándo.
 */
@Injectable({ providedIn: 'root' })
export class Backlog {
  private readonly api = inject(Api);
  private readonly auth = inject(Auth);
  private readonly store = inject(LibraryStore);
  private readonly sync = inject(SyncService);
  private readonly watcher = inject(EnrichmentWatcher);

  constructor() {
    this.restore();
  }

  async load(q: string) {
    this.store.loading.set(true);
    try {
      const { steamid } = await this.api.get<{ steamid: string }>('/api/resolve', { q });
      const games = await this.api.get<Game[]>('/api/games', { steamid });
      const last: LoadedLibrary = { q, steamid, games, at: Date.now() };
      try {
        localStorage.setItem(LAST, JSON.stringify(last));
      } catch {
        // sin espacio o almacenamiento bloqueado: se usa igual, solo que no sobrevivirá a la recarga
      }
      this.open(last);
    } finally {
      this.store.loading.set(false);
    }
  }

  /** Duraciones estimadas por el servidor (datos públicos: valen para cualquier biblioteca). */
  async loadDurations() {
    const steamid = this.store.steamid();
    try {
      const d = await this.api.get<Record<number, Duration>>('/api/durations', { steamid });
      if (steamid === this.store.steamid()) this.store.durations.set(d);
    } catch {
      // sin duraciones la app funciona igual
    }
  }

  /** Recupera la última biblioteca descargada, para no perderla al recargar la página. */
  private restore() {
    try {
      const last = JSON.parse(localStorage.getItem(LAST) || 'null') as LoadedLibrary | null;
      if (last?.steamid && Array.isArray(last.games)) this.open(last);
    } catch {
      // caché corrupta o inaccesible: se empieza de cero
    }
  }

  private open(last: LoadedLibrary) {
    const saved = this.sync.cached(last.steamid);
    this.watcher.reset();
    this.store.open(last, saved);
    void this.watcher.loadStates();
    void this.syncWhenReady();
  }

  /** Sincroniza en cuanto se sepa si hay sesión, y solo si la biblioteca es la tuya. */
  private async syncWhenReady() {
    await this.auth.ready;
    if (!this.store.editable()) return;
    await this.sync.sync();
    await this.watcher.watch();
  }
}

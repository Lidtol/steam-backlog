import { Injectable, effect, inject, signal } from '@angular/core';
import { Api } from './api';
import { EnrichmentWatcher } from './enrichment';
import { Status } from './games';
import { LibraryStore, Saved, emptySaved } from './library-store';
import { Snapshots } from './snapshots';

/** Estados, duelos y sugerencias de "sin final" descartadas, tal como los guarda el servidor. */
interface ServerState {
  status: Record<number, Status>;
  duels: Record<string, number>;
  dismissed?: number[];
}

/**
 * Mantiene iguales el navegador y el servidor: guarda en localStorage cada cambio del store, sube lo que solo esté
 * aquí y, si no coinciden, se queda con lo del servidor. También manda al servidor lo que cambias tú (estados,
 * duelos, sugerencias descartadas).
 */
@Injectable({ providedIn: 'root' })
export class SyncService {
  private readonly api = inject(Api);
  private readonly store = inject(LibraryStore);
  private readonly snapshots = inject(Snapshots);
  private readonly watcher = inject(EnrichmentWatcher);

  /** Error al guardar en el servidor (vacío si todo va bien). */
  readonly syncError = signal('');

  constructor() {
    // Cualquier cambio de lo guardable (venga de una pantalla, del servidor o del enriquecimiento) acaba en
    // localStorage sin que nadie tenga que acordarse de llamar a «guardar». Lee el SteamID junto con los datos: el
    // store los cambia a la vez, así que nunca se guarda lo de una biblioteca con la clave de otra.
    effect(() => {
      const steamid = this.store.steamid();
      const saved = this.store.saved();
      if (!steamid) return;
      try {
        localStorage.setItem(`sb:${steamid}`, JSON.stringify(saved));
      } catch {
        // sin espacio o almacenamiento bloqueado: el cambio sigue en memoria y se guarda en el servidor
      }
    });
  }

  /** Lo guardado en este navegador para un perfil, con los huecos rellenos. */
  cached(steamid: string): Saved {
    const { ach: _oldAchievements, ...cache } = JSON.parse(
      localStorage.getItem(`sb:${steamid}`) || '{}',
    );
    // `ach` eran los logros que consultaba antes el navegador: ahora los consulta el servidor y no se suben
    return { ...emptySaved(), ...cache };
  }

  /**
   * Sube al servidor lo que solo esté en este navegador (lo guardado antes de existir la base de datos, o cambios
   * que no llegaron) y se queda con lo que devuelve, que manda en caso de conflicto.
   */
  async sync() {
    const steamid = this.store.steamid();
    if (!this.store.editable()) return;
    try {
      const server = await this.api.post<ServerState>('/api/state', {
        status: this.store.status(),
        duels: this.store.duels(),
        dismissed: Object.keys(this.store.dismissed()).map(Number),
      });
      if (steamid !== this.store.steamid()) return; // mientras tanto se cargó otro perfil
      this.store.status.set(server.status);
      this.store.duels.set(server.duels);
      if (server.dismissed) {
        this.store.dismissed.set(Object.fromEntries(server.dismissed.map((appid) => [appid, true])));
      }
      this.syncError.set('');
      this.snapshots.schedule();
    } catch (err) {
      this.syncError.set(`No se ha podido sincronizar con el servidor: ${(err as Error).message}`);
    }
  }

  setStatus(appid: number, status: Status) {
    if (!this.store.editable()) return;
    this.store.status.update((s) => ({ ...s, [appid]: status }));
    void this.save(this.api.put('/api/status', { status }, { appid }));
    this.snapshots.schedule();
  }

  /** Quita el estado elegido a mano: vuelve a deducirse por horas y logros. */
  clearStatus(appid: number) {
    if (!this.store.editable()) return;
    this.store.status.update(({ [appid]: _, ...rest }) => rest);
    void this.save(this.api.put('/api/status', { status: '' }, { appid }));
    this.snapshots.schedule();
  }

  /** Anota la respuesta a un duelo y la guarda en el servidor. */
  recordDuel(a: number, b: number, winner: number) {
    const key = a < b ? `${a}|${b}` : `${b}|${a}`;
    this.store.duels.update((d) => ({ ...d, [key]: winner }));
    if (this.store.editable()) void this.save(this.api.post('/api/duels', { a, b, winner }));
  }

  /**
   * Olvida todas las respuestas a duelos, también la cola que salió de ellas. Primero en el servidor: si fallara y se
   * borraran solo aquí, la próxima sincronización las traería de vuelta.
   *
   * @return true si se han borrado
   */
  async resetDuels(): Promise<boolean> {
    if (!this.store.editable()) return false;
    try {
      await this.api.delete('/api/duels');
    } catch (err) {
      this.syncError.set(`No se han podido reiniciar los duelos: ${(err as Error).message}`);
      return false;
    }
    this.store.duels.set({});
    this.store.queue.set([]);
    this.store.queueTag.set('');
    this.syncError.set('');
    return true;
  }

  /** "Sí que tiene final": se guarda en el servidor porque cambia el estado (con todos los logros, cuenta como pasado). */
  dismissSuggestion(appid: number) {
    this.store.dismissed.update((d) => ({ ...d, [appid]: true }));
    if (!this.store.editable()) return;
    void this.save(this.api.put('/api/dismissed', null, { appid })).then(() =>
      this.watcher.loadStates(),
    );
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
}

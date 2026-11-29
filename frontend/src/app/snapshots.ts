import { Injectable, OnDestroy, inject } from '@angular/core';
import { Api } from './api';
import { LibraryStore } from './library-store';

/**
 * Pide al servidor la foto de hoy (juegos por estado) para el historial de estadísticas, juntando los cambios
 * seguidos en una sola petición. Los números los cuenta el servidor con los mismos estados que se ven aquí.
 */
@Injectable({ providedIn: 'root' })
export class Snapshots implements OnDestroy {
  private readonly api = inject(Api);
  private readonly store = inject(LibraryStore);
  private timer: ReturnType<typeof setTimeout> | undefined;

  ngOnDestroy() {
    clearTimeout(this.timer);
  }

  /** Espera `delay` ms sin cambios antes de pedirla: al repasar juegos, cada respuesta no es una petición. */
  schedule(delay = 2000) {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => void this.save(), delay);
  }

  async save() {
    if (!this.store.editable() || !this.store.games().length) return;
    try {
      await this.api.put('/api/stats/today', null);
    } catch {
      // el historial no es crítico: ya se guardará con el próximo cambio
    }
  }
}

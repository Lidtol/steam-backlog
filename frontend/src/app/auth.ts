import { Injectable, computed, inject, signal } from '@angular/core';
import { Api, Me } from './api';

/**
 * Sesión con Steam. Iniciar sesión es salir a Steam (`/api/auth/login`) y volver: la página se recarga, así que
 * basta con preguntar al servidor quién soy al arrancar.
 */
@Injectable({ providedIn: 'root' })
export class Auth {
  private readonly api = inject(Api);

  /** null mientras no ha respondido el servidor. */
  readonly me = signal<Me | null>(null);
  readonly steamid = computed(() => this.me()?.steamid ?? null);
  readonly name = computed(() => this.me()?.name || this.me()?.steamid || '');
  /** Se resuelve cuando se sabe si hay sesión (también si el servidor no responde). */
  readonly ready: Promise<void>;

  constructor() {
    this.ready = this.refresh();
  }

  async refresh() {
    try {
      this.me.set(await this.api.get<Me>('/api/auth/me'));
    } catch {
      this.me.set({ steamid: null, name: null });
    }
  }

  login() {
    location.href = '/api/auth/login';
  }

  async logout() {
    await this.api.post('/api/auth/logout', {});
    this.me.set({ steamid: null, name: null });
  }
}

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

  /** Si el servidor no cierra la sesión, se deja todo como está: seguirías dentro. */
  async logout() {
    await this.api.post('/api/auth/logout', {});
    this.forget();
  }

  /** Borra todo lo tuyo del servidor (también cierra la sesión) y de este navegador. */
  async deleteAccount() {
    await this.api.delete('/api/me');
    this.forget();
  }

  /**
   * El servidor ya no reconoce la sesión (ha caducado o se cerró en otra pestaña). No se borra nada de este
   * navegador: los cambios sin guardar siguen ahí para cuando vuelvas a entrar.
   */
  expire() {
    this.me.set({ steamid: null, name: null });
  }

  private forget() {
    clearLocalData();
    this.me.set({ steamid: null, name: null });
  }
}

/**
 * Borra de localStorage todo lo de la app: la última biblioteca cargada (`sb:last`) y los datos de cada perfil
 * (`sb:<steamid>`), también los de otros perfiles mirados. En un ordenador compartido, el siguiente no debe ver nada.
 */
export function clearLocalData() {
  try {
    const keys: string[] = [];
    for (let i = 0; i < localStorage.length; i++) keys.push(localStorage.key(i)!);
    // se recogen antes de borrar: al quitar una clave cambian los índices
    keys.filter((k) => k.startsWith('sb:')).forEach((k) => localStorage.removeItem(k));
  } catch {
    // almacenamiento bloqueado: no hay nada guardado que borrar
  }
}

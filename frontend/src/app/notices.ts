import { Injectable, signal } from '@angular/core';

/**
 * Aviso general que se pinta en la cabecera, en cualquier pantalla: la sesión ha caducado, vas muy rápido, el login
 * de Steam ha fallado... Lo que solo afecta a una pantalla (un error al cargar las estadísticas) lo enseña esa
 * pantalla, junto al botón de reintentar.
 */
@Injectable({ providedIn: 'root' })
export class Notices {
  readonly message = signal('');

  show(message: string) {
    this.message.set(message);
  }

  clear() {
    this.message.set('');
  }
}

import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { LibraryStore } from '../library-store';

/**
 * Lo que enseñan qué jugar, descubrir y estadísticas mientras tu biblioteca no está cargada: al recargar en una de
 * esas pantallas, la app la está descargando todavía, o ha fallado (el motivo sale en el aviso de arriba). Sin esto,
 * dirían «no hay juegos» durante un momento.
 */
@Component({
  selector: 'app-own-library',
  imports: [RouterLink],
  template: `
    @if (store.loading()) {
      <p class="sim-status" role="status">
        <span class="spinner" aria-hidden="true"></span>Cargando tu biblioteca de Steam…
      </p>
    } @else {
      <p class="sim-status">
        Para esto hace falta tu biblioteca, y no está cargada.
        <a routerLink="/biblioteca">Ve a la biblioteca</a> para cargarla.
      </p>
    }
  `,
})
export class OwnLibrary {
  protected readonly store = inject(LibraryStore);
}

import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Auth } from '../auth';
import { LibraryStore } from '../library-store';
import { Today } from '../today/today';

/**
 * Portada: lo más valioso de la app (qué jugar y qué descubrir) a la vista desde el primer momento, en vez de
 * escondido debajo de la tabla. Con tu biblioteca cargada, empieza por una sugerencia para hoy. Sin sesión, explica
 * qué hace la app y cómo entrar.
 */
@Component({
  selector: 'app-home',
  imports: [RouterLink, Today],
  templateUrl: './home.html',
  styleUrl: './home.css',
})
export class Home {
  protected readonly auth = inject(Auth);
  protected readonly store = inject(LibraryStore);
}

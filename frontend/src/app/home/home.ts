import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Auth } from '../auth';

/**
 * Portada: lo más valioso de la app (qué jugar y qué descubrir) a la vista desde el primer momento, en vez de
 * escondido debajo de la tabla. Sin sesión, explica qué hace la app y cómo entrar.
 */
@Component({
  selector: 'app-home',
  imports: [RouterLink],
  templateUrl: './home.html',
  styleUrl: './home.css',
})
export class Home {
  protected readonly auth = inject(Auth);
}

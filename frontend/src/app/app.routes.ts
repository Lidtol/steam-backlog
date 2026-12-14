import { Routes } from '@angular/router';
import { authGuard } from './auth.guard';

/**
 * Una URL por pantalla, para poder enlazarlas, volver atrás y recargar sin perder dónde estabas. Cada pantalla se
 * descarga al entrar en ella (loadComponent): quien solo mira su biblioteca no se baja el código de las gráficas.
 *
 * Si añades una ruta, añádela también en SpaController (backend), o recargar en ella dará un 404.
 */
export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'Steam Backlog',
    loadComponent: () => import('./home/home').then((m) => m.Home),
  },
  {
    // pública: se puede mirar la biblioteca de cualquiera sin sesión, en modo lectura
    path: 'biblioteca',
    title: 'Biblioteca · Steam Backlog',
    loadComponent: () => import('./library/library').then((m) => m.Library),
  },
  {
    path: 'que-jugar',
    title: '¿Qué juego hoy? · Steam Backlog',
    canActivate: [authGuard],
    loadComponent: () => import('./picker/picker').then((m) => m.Picker),
  },
  {
    path: 'descubrir',
    title: 'Descubrir · Steam Backlog',
    canActivate: [authGuard],
    loadComponent: () => import('./similar/similar').then((m) => m.Similar),
  },
  {
    path: 'comparar',
    title: 'Comparar · Steam Backlog',
    canActivate: [authGuard],
    loadComponent: () => import('./compare/compare').then((m) => m.Compare),
  },
  {
    path: 'estadisticas',
    title: 'Estadísticas · Steam Backlog',
    canActivate: [authGuard],
    loadComponent: () => import('./stats/stats').then((m) => m.Stats),
  },
  { path: '**', redirectTo: '' },
];

import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { Auth } from './auth';
import { Notices } from './notices';

/**
 * Pantallas que necesitan sesión (qué jugar, descubrir, estadísticas). Espera a que el servidor diga quién eres:
 * al recargar en /estadisticas, el signal de Auth aún está vacío durante un momento, y decidir con él mandaría a la
 * portada a alguien que sí ha iniciado sesión.
 */
export const authGuard: CanActivateFn = async () => {
  // inject solo funciona antes del primer await
  const auth = inject(Auth);
  const router = inject(Router);
  const notices = inject(Notices);
  await auth.ready;
  if (auth.steamid()) return true;
  notices.show('Inicia sesión con Steam para usar esto.');
  return router.createUrlTree(['/']);
};

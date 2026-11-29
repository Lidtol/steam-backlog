import { HttpInterceptorFn } from '@angular/common/http';
import { Injector, inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, throwError } from 'rxjs';
import { toApiError } from './api';
import { Auth } from './auth';
import { Notices } from './notices';

/**
 * Todos los errores de la API pasan por aquí: salen como ApiError con el mensaje en español, y lo que vale para
 * cualquier pantalla se resuelve en un solo sitio.
 * <ul>
 *   <li>401: la sesión ha caducado (o se cerró en otra pestaña). Se da por cerrada, se avisa y se vuelve a la
 *       portada, igual que haría el guard: las pantallas privadas no sirven sin sesión.</li>
 *   <li>429: se avisa de cuánto hay que esperar.</li>
 * </ul>
 * No toca las cabeceras de la petición, así que el token CSRF lo sigue poniendo Angular como siempre.
 */
export const apiErrorInterceptor: HttpInterceptorFn = (req, next) => {
  const notices = inject(Notices);
  // Auth hace peticiones al crearse, así que pedirlo aquí directamente sería un ciclo (Auth → HttpClient → este
  // interceptor → Auth). Se pide solo cuando llega un 401, y para entonces Auth ya existe.
  const injector = inject(Injector);
  return next(req).pipe(
    catchError((e: unknown) => {
      const error = toApiError(e);
      if (error.status === 401) sessionLost(injector, notices);
      if (error.status === 429) notices.show(error.message);
      return throwError(() => error);
    }),
  );
};

function sessionLost(injector: Injector, notices: Notices) {
  const auth = injector.get(Auth);
  if (!auth.steamid()) return; // sin sesión no hay nada que haya caducado: la pantalla ya explica qué falta
  auth.expire();
  notices.show('Tu sesión ha caducado. Vuelve a iniciar sesión con Steam.');
  void injector.get(Router).navigateByUrl('/');
}

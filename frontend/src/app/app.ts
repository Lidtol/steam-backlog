import { Component, Injector, afterNextRender, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter, skip } from 'rxjs';
import { Auth } from './auth';
import { Backlog } from './backlog';
import { LibraryStore } from './library-store';
import { Notices } from './notices';

/** Mensajes para cuando Steam devuelve a la app sin haber iniciado sesión (?login=...). */
const LOGIN_ERRORS: Record<string, string> = {
  fallido: 'Steam no ha confirmado el inicio de sesión. Vuelve a intentarlo.',
  caducado: 'El inicio de sesión ha caducado. Vuelve a intentarlo.',
};

/**
 * Lo común a todas las pantallas: la sesión, la navegación, los avisos y el pie. Cada pantalla se pinta en el
 * router-outlet según la URL (app.routes.ts).
 */
@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
  private readonly backlog = inject(Backlog);
  private readonly store = inject(LibraryStore);
  protected readonly auth = inject(Auth);
  protected readonly notices = inject(Notices);

  protected readonly deleting = signal(false);
  protected readonly deleteError = signal('');

  constructor() {
    const login = new URLSearchParams(location.search).get('login');
    if (login) {
      this.notices.show(LOGIN_ERRORS[login] ?? '');
      history.replaceState(null, '', location.pathname);
    }
    this.focusTitleOnNavigation();
    void this.start();
  }

  /**
   * Al cambiar de pantalla sin recargar, el lector de pantalla no se entera de nada y el foco se queda en el enlace
   * pulsado. Se pasa al h1 de la pantalla nueva, que dice dónde estás. En la primera carga no: ahí el navegador ya
   * empieza por arriba.
   */
  private focusTitleOnNavigation() {
    const injector = inject(Injector);
    inject(Router)
      .events.pipe(
        filter((e) => e instanceof NavigationEnd),
        skip(1),
        takeUntilDestroyed(),
      )
      .subscribe(() =>
        // tras pintar la pantalla nueva: hasta entonces su h1 no existe
        afterNextRender(() => document.querySelector<HTMLElement>('main h1')?.focus(), {
          injector,
        }),
      );
  }

  /**
   * Con sesión, tu biblioteca se carga sola, también si lo último que miraste fue la de otra persona: entras para
   * ver la tuya, y la de otros se sigue pudiendo ver desde la biblioteca.
   */
  private async start() {
    await this.auth.ready;
    const me = this.auth.steamid();
    try {
      if (me && this.store.steamid() !== me) await this.backlog.load(me);
      if (this.store.loadedAt() !== null) void this.backlog.loadDurations();
    } catch (err) {
      this.notices.show((err as Error).message);
    }
  }

  /**
   * Tras cerrar sesión o borrar tus datos se recarga la página de inicio: así desaparece también la biblioteca que
   * sigue en pantalla y en memoria, y el siguiente que use el ordenador no ve nada tuyo.
   */
  protected async logout() {
    try {
      await this.auth.logout();
      location.assign('/');
    } catch (err) {
      this.notices.show((err as Error).message);
    }
  }

  protected async deleteAccount() {
    this.deleting.set(true);
    this.deleteError.set('');
    try {
      await this.auth.deleteAccount();
      location.assign('/');
    } catch (err) {
      this.deleteError.set((err as Error).message);
      this.deleting.set(false);
    }
  }
}

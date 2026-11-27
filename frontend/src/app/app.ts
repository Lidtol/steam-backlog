import { Component, computed, inject, signal } from '@angular/core';
import { Game } from './api';
import { Auth } from './auth';
import { Backlog, STATUSES, Status, aboutTime, ago } from './backlog';
import { Picker } from './picker/picker';
import { Review } from './review/review';
import { Similar } from './similar/similar';
import { Stats } from './stats/stats';

/** Mensajes para cuando Steam devuelve a la app sin haber iniciado sesión (?login=...). */
const LOGIN_ERRORS: Record<string, string> = {
  fallido: 'Steam no ha confirmado el inicio de sesión. Vuelve a intentarlo.',
  caducado: 'El inicio de sesión ha caducado. Vuelve a intentarlo.',
};

@Component({
  selector: 'app-root',
  imports: [Picker, Similar, Review, Stats],
  templateUrl: './app.html',
})
export class App {
  protected readonly backlog = inject(Backlog);
  protected readonly auth = inject(Auth);
  protected readonly statuses = STATUSES;

  protected readonly msg = signal('');
  protected readonly loading = signal(false);
  protected readonly loaded = computed(() => this.backlog.loadedAt() !== null);
  protected readonly loadedAt = computed(() => {
    const at = this.backlog.loadedAt();
    return at === null
      ? ''
      : new Date(at).toLocaleString('es-ES', { dateStyle: 'medium', timeStyle: 'short' });
  });
  protected readonly deleting = signal(false);
  protected readonly deleteError = signal('');
  protected readonly search = signal('');
  protected readonly filter = signal<Status | ''>('');

  /**
   * Progreso del enriquecimiento para la barra, solo mientras quedan juegos pendientes, y cuánto falta (vacío
   * mientras no se sabe).
   */
  protected readonly enriching = computed(() => {
    const e = this.backlog.enrichment();
    if (!e || e.pending === 0) return null;
    const total = e.pending + e.done + e.failed;
    const eta = this.backlog.enrichmentEta();
    return { done: e.done + e.failed, total, eta: eta === null ? '' : aboutTime(eta) };
  });

  /** Juegos con horas sin estado confirmado, para el botón "Repasar mis juegos". */
  protected readonly toReview = computed(() => {
    this.backlog.version();
    return this.backlog.toReview().length;
  });

  /** Hay sesión pero la biblioteca cargada es de otra persona. */
  protected readonly othersLibrary = computed(
    () => !!this.auth.steamid() && this.loaded() && !this.backlog.editable(),
  );

  constructor() {
    const login = new URLSearchParams(location.search).get('login');
    if (login) {
      this.msg.set(LOGIN_ERRORS[login] ?? '');
      history.replaceState(null, '', location.pathname);
    }
    void this.start();
  }

  /** Al entrar con sesión y sin biblioteca cargada, se carga la tuya. */
  private async start() {
    await this.auth.ready;
    const me = this.auth.steamid();
    if (me && !this.loaded()) await this.load(me);
    else if (this.loaded()) void this.backlog.loadDurations();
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
      this.msg.set((err as Error).message);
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

  protected readonly summary = computed(() => {
    const counts = this.backlog.counts();
    const withEnd = this.backlog.games().length - counts.sin_final;
    const pct = withEnd ? Math.round((counts.pasado / withEnd) * 100) : 0;
    return (
      `${counts.pasado} pasados de ${withEnd} juegos con final (${pct} %)` +
      (counts.sin_final ? `, ${counts.sin_final} sin final` : '')
    );
  });

  /** Juegos que coinciden con la búsqueda y el filtro (sin límite). */
  protected readonly matches = computed(() => {
    this.backlog.version();
    const term = this.search().toLowerCase();
    const filter = this.filter();
    return this.backlog
      .games()
      .filter(
        (g) =>
          g.name.toLowerCase().includes(term) && (!filter || this.backlog.statusOf(g) === filter),
      );
  });

  /** Máximo de filas pintadas a la vez, para que la tabla no se vuelva lenta. */
  protected readonly maxRows = 300;

  protected readonly rows = computed(() => {
    this.backlog.version();
    return this.matches()
      .slice(0, this.maxRows)
      .map((g) => {
        const hint = this.backlog.endless(g.appid);
        return {
          game: g,
          ach: this.backlog.achievements(g.appid),
          status: this.backlog.statusOf(g),
          suggestion: !this.backlog.saved.status[g.appid] ? hint : null,
          stale: this.backlog.isStale(g),
          lastPlayed: ago(g.lastPlayed),
          duration: this.backlog.durations()[g.appid] ?? null,
        };
      });
  });

  protected async load(q: string) {
    this.loading.set(true);
    this.msg.set('');
    try {
      await this.backlog.load(q);
      void this.backlog.loadDurations();
    } catch (err) {
      this.msg.set((err as Error).message);
    } finally {
      this.loading.set(false);
    }
  }

  protected setStatus(g: Game, status: string) {
    this.backlog.setStatus(g.appid, status as Status);
  }

  protected clearFilters() {
    this.search.set('');
    this.filter.set('');
  }

  protected hours(g: Game) {
    return (g.minutes / 60).toFixed(1);
  }

  protected durationTitle(d: { hours: number; samples: number; source: string }) {
    return d.source === 'pasados'
      ? `Mediana de ${d.samples} perfiles que se lo han pasado`
      : `Aproximación: mediana de las horas de ${d.samples} perfiles que lo han jugado`;
  }

  protected hideImage(e: Event) {
    (e.target as HTMLElement).style.visibility = 'hidden';
  }
}

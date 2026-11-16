import { Component, computed, inject, signal } from '@angular/core';
import { Game } from './api';
import { Backlog, STATUSES, Status } from './backlog';
import { Picker } from './picker/picker';
import { Review } from './review/review';
import { Similar } from './similar/similar';

@Component({
  selector: 'app-root',
  imports: [Picker, Similar, Review],
  templateUrl: './app.html',
})
export class App {
  protected readonly backlog = inject(Backlog);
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
  protected readonly search = signal('');
  protected readonly filter = signal<Status | ''>('');
  protected readonly progress = signal('');
  protected readonly checking = signal(false);
  protected readonly detecting = signal(false);

  /** Juegos con horas sin estado confirmado, para el botón "Repasar mis juegos". */
  protected readonly toReview = computed(() => {
    this.backlog.version();
    return this.backlog.toReview().length;
  });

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
        const hint = this.backlog.saved.store[g.appid];
        return {
          game: g,
          ach: this.backlog.saved.ach[g.appid],
          status: this.backlog.statusOf(g),
          suggestion: !this.backlog.saved.status[g.appid] && hint?.endless ? hint : null,
        };
      });
  });

  protected async load(q: string) {
    this.loading.set(true);
    this.msg.set('');
    try {
      await this.backlog.load(q);
    } catch (err) {
      this.msg.set((err as Error).message);
    } finally {
      this.loading.set(false);
    }
  }

  protected setStatus(g: Game, status: string) {
    this.backlog.setStatus(g.appid, status as Status);
  }

  protected async checkAchievements() {
    this.checking.set(true);
    await this.backlog.checkAchievements((m) => this.progress.set(m));
    this.checking.set(false);
  }

  protected async detectEndless() {
    this.detecting.set(true);
    await this.backlog.detectEndless((m) => this.progress.set(m));
    this.detecting.set(false);
  }

  protected clearFilters() {
    this.search.set('');
    this.filter.set('');
  }

  protected hours(g: Game) {
    return (g.minutes / 60).toFixed(1);
  }

  protected hideImage(e: Event) {
    (e.target as HTMLElement).style.visibility = 'hidden';
  }
}

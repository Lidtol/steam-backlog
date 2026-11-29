import { NgTemplateOutlet } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Game } from '../api';
import { Auth } from '../auth';
import {
  Backlog,
  SORTS,
  SORT_OPTIONS,
  STATUSES,
  Sort,
  Status,
  aboutTime,
  ago,
  sortGames,
} from '../backlog';
import { Review } from '../review/review';

/**
 * Orden de la tabla elegido la última vez. Es una preferencia de cómo ver la tabla, no un dato de la biblioteca: se
 * queda en el navegador y no va al servidor. Empieza por «sb:», así que se borra al cerrar sesión con lo demás.
 */
const SORT_KEY = 'sb:sort';

function savedSort(): Sort {
  try {
    const s = localStorage.getItem(SORT_KEY);
    return s && Object.hasOwn(SORTS, s) ? (s as Sort) : 'horas'; // uno que ya no exista (de otra versión) vuelve al de siempre
  } catch {
    return 'horas';
  }
}

/**
 * /biblioteca: la tabla con todos los juegos, su estado y el resumen. Es pública: sin sesión, o con la biblioteca
 * de otra persona, se ve en modo lectura. Repasar mis juegos sigue siendo un diálogo encima de la tabla: es una
 * tarea corta sobre estos mismos juegos y, al cerrarlo, ves la tabla ya actualizada.
 */
@Component({
  selector: 'app-library',
  imports: [NgTemplateOutlet, Review, RouterLink],
  templateUrl: './library.html',
  styleUrl: './library.css',
})
export class Library {
  protected readonly backlog = inject(Backlog);
  protected readonly auth = inject(Auth);
  protected readonly statuses = STATUSES;

  protected readonly msg = signal('');
  protected readonly loaded = computed(() => this.backlog.loadedAt() !== null);
  protected readonly loadedAt = computed(() => {
    const at = this.backlog.loadedAt();
    return at === null
      ? ''
      : new Date(at).toLocaleString('es-ES', { dateStyle: 'medium', timeStyle: 'short' });
  });
  protected readonly search = signal('');
  protected readonly filter = signal<Status | ''>('');
  protected readonly sortOptions = SORT_OPTIONS;
  protected readonly sort = signal<Sort>(savedSort());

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

  protected readonly summary = computed(() => {
    const counts = this.backlog.counts();
    const withEnd = this.backlog.games().length - counts.sin_final;
    const pct = withEnd ? Math.round((counts.pasado / withEnd) * 100) : 0;
    return (
      `${counts.pasado} pasados de ${withEnd} juegos con final (${pct} %)` +
      (counts.sin_final ? `, ${counts.sin_final} sin final` : '')
    );
  });

  /**
   * Juegos que coinciden con la búsqueda y el filtro (sin límite), en el orden elegido. Se ordena antes de recortar a
   * {@link maxRows}: si no, en una biblioteca grande solo se ordenarían los 300 más jugados.
   */
  protected readonly matches = computed(() => {
    this.backlog.version();
    const term = this.search().toLowerCase();
    const filter = this.filter();
    const found = this.backlog
      .games()
      .filter(
        (g) =>
          g.name.toLowerCase().includes(term) && (!filter || this.backlog.statusOf(g) === filter),
      );
    const durations = this.backlog.durations();
    return sortGames(found, this.sort(), (g) => ({
      status: this.backlog.statusOf(g),
      ach: this.backlog.achievements(g.appid),
      duration: durations[g.appid]?.hours ?? null,
    }));
  });

  protected setSort(sort: Sort) {
    this.sort.set(sort);
    try {
      localStorage.setItem(SORT_KEY, sort);
    } catch {
      // almacenamiento lleno o bloqueado: el orden vale para esta visita, solo que no se recordará
    }
  }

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
    this.msg.set('');
    try {
      await this.backlog.load(q);
      void this.backlog.loadDurations();
    } catch (err) {
      this.msg.set((err as Error).message);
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

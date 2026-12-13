import { NgTemplateOutlet } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Game } from '../api';
import { Auth } from '../auth';
import { Backlog } from '../backlog';
import { EnrichmentWatcher } from '../enrichment';
import { SORTS, SORT_OPTIONS, STATUSES, Sort, Status, aboutTime, ago, sortGames } from '../games';
import { LibraryStore } from '../library-store';
import { SyncService } from '../sync';
import { Review } from '../review/review';
import { LikeThis } from './like-this';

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
  imports: [NgTemplateOutlet, Review, RouterLink, LikeThis],
  templateUrl: './library.html',
  styleUrl: './library.css',
})
export class Library {
  private readonly backlog = inject(Backlog);
  protected readonly store = inject(LibraryStore);
  protected readonly sync = inject(SyncService);
  private readonly watcher = inject(EnrichmentWatcher);
  protected readonly auth = inject(Auth);
  protected readonly statuses = STATUSES;

  protected readonly msg = signal('');
  protected readonly loaded = computed(() => this.store.loadedAt() !== null);
  protected readonly loadedAt = computed(() => {
    const at = this.store.loadedAt();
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
    const e = this.watcher.enrichment();
    if (!e || e.pending === 0) return null;
    const total = e.pending + e.done + e.failed;
    const eta = this.watcher.eta();
    return { done: e.done + e.failed, total, eta: eta === null ? '' : aboutTime(eta) };
  });

  /** Juegos con horas sin estado confirmado, para el botón "Repasar mis juegos". */
  protected readonly toReview = computed(() => this.store.toReview().length);

  /** Hay sesión pero la biblioteca cargada es de otra persona. */
  protected readonly othersLibrary = computed(
    () => !!this.auth.steamid() && this.loaded() && !this.store.editable(),
  );

  protected readonly summary = computed(() => {
    const counts = this.store.counts();
    const withEnd = this.store.games().length - counts.sin_final;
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
    const term = this.search().toLowerCase();
    const filter = this.filter();
    const found = this.store
      .games()
      .filter(
        (g) =>
          g.name.toLowerCase().includes(term) && (!filter || this.store.statusOf(g) === filter),
      );
    const durations = this.store.durations();
    return sortGames(found, this.sort(), (g) => ({
      status: this.store.statusOf(g),
      ach: this.store.achievements(g.appid),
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
    return this.matches()
      .slice(0, this.maxRows)
      .map((g) => {
        const hint = this.store.endless(g.appid);
        return {
          game: g,
          ach: this.store.achievements(g.appid),
          status: this.store.statusOf(g),
          suggestion: !this.store.status()[g.appid] ? hint : null,
          stale: this.store.isStale(g),
          lastPlayed: ago(g.lastPlayed),
          duration: this.store.durations()[g.appid] ?? null,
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
    this.sync.setStatus(g.appid, status as Status);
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

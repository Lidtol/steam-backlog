import {
  Component,
  DestroyRef,
  ElementRef,
  computed,
  effect,
  inject,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { Api, Stats as StatsData } from '../api';
import { LibraryStore } from '../library-store';
import { Snapshots } from '../snapshots';
import { OwnLibrary } from '../own-library/own-library';
import { Challenges } from './challenges';

/**
 * Medidas del gráfico de historial en píxeles. El ancho es el del contenedor (se mide), para que el texto no se
 * encoja en pantallas estrechas.
 */
const H = 220;
const PAD = { top: 16, right: 92, bottom: 28, left: 40 };

interface Series {
  key: 'backlog' | 'pasado';
  label: string;
  values: number[];
}

/**
 * Estadísticas de tu biblioteca: cómo evoluciona el backlog (una foto al día, guardada en el servidor), horas por
 * etiqueta y en qué año jugaste por última vez a cada juego. Es la pantalla /estadisticas.
 */
@Component({
  selector: 'app-stats',
  imports: [OwnLibrary, Challenges],
  templateUrl: './stats.html',
  styleUrl: './stats.css',
})
export class Stats {
  private readonly api = inject(Api);
  protected readonly store = inject(LibraryStore);
  private readonly snapshots = inject(Snapshots);
  private readonly chart = viewChild<ElementRef<HTMLElement>>('chart');
  /** Ancho del gráfico en píxeles. */
  protected readonly W = signal(600);

  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly data = signal<StatsData | null>(null);
  /** Día bajo el puntero en el gráfico de historial (índice), o null. */
  protected readonly hover = signal<number | null>(null);

  protected readonly H = H;

  constructor() {
    // en cuanto tu biblioteca esté cargada (al recargar en /estadisticas tarda un momento): la foto de hoy sale de ella
    effect(() => {
      if (this.store.editable()) untracked(() => void this.refresh());
    });
    if (typeof ResizeObserver === 'undefined') return; // p. ej. en los tests (jsdom): se queda en 600 px
    const resize = new ResizeObserver(([entry]) => {
      if (entry.contentRect.width > 0) this.W.set(Math.round(entry.contentRect.width));
    });
    effect(() => {
      resize.disconnect();
      const el = this.chart()?.nativeElement;
      if (el) resize.observe(el);
    });
    inject(DestroyRef).onDestroy(() => resize.disconnect());
  }
  protected readonly PAD = PAD;

  protected async refresh() {
    this.loading.set(true);
    this.error.set('');
    try {
      await this.snapshots.save(); // que la foto de hoy esté al día antes de pintarla
      this.data.set(await this.api.get<StatsData>('/api/stats'));
    } catch (err) {
      this.error.set((err as Error).message);
    } finally {
      this.loading.set(false);
    }
  }

  protected readonly series = computed<Series[]>(() => {
    const h = this.data()?.history ?? [];
    const c = (d: (typeof h)[number], k: string) => d.counts[k] ?? 0;
    return [
      {
        key: 'backlog',
        label: 'Por jugar',
        values: h.map((d) => c(d, 'sin_tocar') + c(d, 'pendiente') + c(d, 'jugando')),
      },
      { key: 'pasado', label: 'Pasados', values: h.map((d) => c(d, 'pasado')) },
    ];
  });

  /** Máximo del eje Y, redondeado hacia arriba a un número "bonito". */
  protected readonly yMax = computed(() => {
    const max = Math.max(1, ...this.series().flatMap((s) => s.values));
    const step = 10 ** Math.floor(Math.log10(max));
    return Math.ceil(max / step) * step;
  });

  protected readonly yTicks = computed(() => [0, 0.5, 1].map((f) => Math.round(this.yMax() * f)));

  protected x(i: number) {
    const n = this.data()?.history.length ?? 1;
    const inner = this.W() - PAD.left - PAD.right;
    return n <= 1 ? PAD.left + inner / 2 : PAD.left + (inner * i) / (n - 1);
  }

  protected y(v: number) {
    return PAD.top + (H - PAD.top - PAD.bottom) * (1 - v / this.yMax());
  }

  protected path(values: number[]) {
    return values.map((v, i) => `${i ? 'L' : 'M'}${this.x(i)},${this.y(v)}`).join(' ');
  }

  /** Etiquetas del eje X: primer y último día (y el del medio si hay sitio). */
  protected readonly xLabels = computed(() => {
    const h = this.data()?.history ?? [];
    const idx =
      h.length > 2 ? [0, Math.floor((h.length - 1) / 2), h.length - 1] : h.map((_, i) => i);
    return [...new Set(idx)].map((i) => ({ i, text: this.day(h[i].date) }));
  });

  protected onMove(e: PointerEvent) {
    const n = this.data()?.history.length ?? 0;
    if (!n) return;
    const svg = e.currentTarget as SVGSVGElement;
    const box = svg.getBoundingClientRect();
    const vx = e.clientX - box.left;
    let best = 0;
    for (let i = 1; i < n; i++)
      if (Math.abs(this.x(i) - vx) < Math.abs(this.x(best) - vx)) best = i;
    this.hover.set(best);
  }

  /** El tooltip va al lado de la línea vertical (a la izquierda si no cabe a la derecha), sin tapar los puntos. */
  protected tipStyle(i: number) {
    const x = this.x(i);
    return x > this.W() - 180 ? { right: `${this.W() - x + 12}px` } : { left: `${x + 12}px` };
  }

  protected day(iso: string) {
    return new Date(iso + 'T00:00:00').toLocaleDateString('es-ES', {
      day: 'numeric',
      month: 'short',
    });
  }

  /** 0,425 → 43: peso relativo del perfil de gustos, en porcentaje. */
  protected percent(weight: number) {
    return Math.round(weight * 100);
  }

  protected readonly maxTagHours = computed(() =>
    Math.max(1, ...(this.data()?.hoursByTag ?? []).map((t) => t.hours)),
  );

  protected readonly maxYear = computed(() =>
    Math.max(1, ...(this.data()?.lastPlayedByYear ?? []).map((y) => y.games)),
  );

  protected hours(h: number) {
    return h >= 100 ? Math.round(h).toLocaleString('es-ES') : h.toLocaleString('es-ES');
  }
}

import { Component, OnDestroy, computed, inject, signal } from '@angular/core';
import { Api, Game, Scored } from '../api';
import { LibraryStore } from '../library-store';

/** Cuántos de los mejores candidatos entran en la ruleta. */
export const SLOTS = 5;
/** Vueltas completas antes de pararse en el elegido. */
const LAPS = 3;

/**
 * Por dónde pasa la luz de la ruleta: {@code laps} vueltas completas a las {@code n} casillas y luego hasta
 * {@code winner}. Siempre acaba en el elegido.
 */
export function spinPath(n: number, winner: number, laps = LAPS): number[] {
  return Array.from({ length: laps * n + winner + 1 }, (_, i) => i % n);
}

/** Cuánto se queda la luz en el paso {@code i} de {@code total}: rápido al principio, frenando al final. */
export function stepDelay(i: number, total: number) {
  const t = i / Math.max(1, total - 1);
  return Math.round(40 + 360 * t * t * t);
}

/** Si el sistema pide menos movimiento: entonces la ruleta va directa al resultado. */
function reducedMotion() {
  return !!globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

/**
 * Ruleta entre los {@link SLOTS} mejores candidatos del recomendador, para cuando cuesta elegir entre varios que
 * encajan. Se puede repetir sin volver a pedir la lista.
 */
@Component({
  selector: 'app-roulette',
  templateUrl: './roulette.html',
  styleUrl: './roulette.css',
})
export class Roulette implements OnDestroy {
  private readonly api = inject(Api);
  private readonly store = inject(LibraryStore);

  protected readonly slots = signal<Game[]>([]);
  /** Casilla iluminada (-1: ninguna). */
  protected readonly lit = signal(-1);
  protected readonly spinning = signal(false);
  protected readonly winner = signal<Game | null>(null);
  protected readonly error = signal('');
  protected readonly canSpin = computed(() => !this.spinning());
  private timer: ReturnType<typeof setTimeout> | undefined;
  private stopped = false;

  ngOnDestroy() {
    this.stopped = true;
    clearTimeout(this.timer);
  }

  /** Pide la lista la primera vez y gira; las siguientes, gira entre los mismos. */
  protected async spin() {
    if (this.spinning()) return;
    this.error.set('');
    this.winner.set(null);
    this.spinning.set(true);
    try {
      if (!this.slots().length) this.slots.set(await this.best());
      const slots = this.slots();
      if (!slots.length) {
        this.error.set('No hay candidatos para la ruleta: todos están pasados, abandonados o sin final.');
        return;
      }
      const w = Math.floor(Math.random() * slots.length);
      if (!reducedMotion()) {
        const path = spinPath(slots.length, w);
        for (let i = 0; i < path.length && !this.stopped; i++) {
          this.lit.set(path[i]);
          await new Promise((r) => (this.timer = setTimeout(r, stepDelay(i, path.length))));
        }
      }
      this.lit.set(w);
      this.winner.set(slots[w]);
    } catch (err) {
      this.error.set(`No he podido preparar la ruleta: ${(err as Error).message}`);
    } finally {
      this.spinning.set(false);
    }
  }

  /** Los mejores según el servidor que siguen siendo candidatos en tu biblioteca. */
  private async best(): Promise<Game[]> {
    const scores = await this.api.get<Scored[]>('/api/recommendations/backlog');
    const games = new Map(this.store.candidates().map((g) => [g.appid, g]));
    return scores
      .map((s) => games.get(s.appid))
      .filter((g): g is Game => !!g)
      .slice(0, SLOTS);
  }
}

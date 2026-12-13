import { Component, effect, inject, input, signal, untracked } from '@angular/core';
import { Api, Challenge } from '../api';

export const KINDS: readonly [Challenge['kind'], string][] = [
  ['pasar', 'Juegos pasados'],
  ['horas', 'Horas jugadas'],
  ['reducir', 'Juegos que salen del backlog'],
];

/**
 * Retos del mes en curso («pasar 3 juegos», «jugar 20 horas», «reducir el backlog en 5»), dentro de /estadisticas.
 * El progreso lo calcula el servidor con las fotos diarias, así que se vuelve a pedir cada vez que cambian las
 * estadísticas (`stats`): justo después de guardar la foto de hoy.
 */
@Component({
  selector: 'app-challenges',
  templateUrl: './challenges.html',
  styleUrl: './challenges.css',
})
export class Challenges {
  private readonly api = inject(Api);
  /** Las estadísticas que se están enseñando: cuando cambian, el progreso también. */
  readonly stats = input<unknown>();

  protected readonly KINDS = KINDS;
  protected readonly list = signal<Challenge[] | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal(false);
  protected readonly kind = signal<Challenge['kind']>('pasar');
  protected readonly target = signal(3);
  /** El mes en palabras: «diciembre de 2026». */
  protected readonly monthName = new Date().toLocaleDateString('es-ES', {
    month: 'long',
    year: 'numeric',
  });

  constructor() {
    effect(() => {
      this.stats();
      untracked(() => void this.load());
    });
  }

  private async load() {
    try {
      this.list.set(await this.api.get<Challenge[]>('/api/challenges'));
      this.error.set('');
    } catch (err) {
      this.error.set((err as Error).message);
    }
  }

  protected async save(e: Event) {
    e.preventDefault();
    await this.run(async () => {
      this.list.set(
        await this.api.put<Challenge[]>('/api/challenges', {
          kind: this.kind(),
          target: this.target(),
        }),
      );
    });
  }

  protected async remove(c: Challenge) {
    await this.run(async () => {
      await this.api.delete('/api/challenges', { kind: c.kind });
      this.list.update((l) => (l ?? []).filter((x) => x.kind !== c.kind));
    });
  }

  private async run(action: () => Promise<void>) {
    this.busy.set(true);
    this.error.set('');
    try {
      await action();
    } catch (err) {
      this.error.set((err as Error).message);
    } finally {
      this.busy.set(false);
    }
  }

  /** Si ya hay un reto de ese tipo, el botón lo cambia en vez de añadir otro. */
  protected exists(kind: string) {
    return (this.list() ?? []).some((c) => c.kind === kind);
  }

  protected percent(c: Challenge) {
    return Math.min(100, Math.round((100 * c.progress) / c.target));
  }

  protected setTarget(value: string) {
    const n = Math.round(Number(value));
    this.target.set(Number.isFinite(n) ? Math.min(1000, Math.max(1, n)) : 1);
  }
}

import { Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, Game, Scored } from '../api';
import { LibraryStore } from '../library-store';

/** Lo descartado con «Hoy no me apetece»: vale solo para el día en que se descartó. */
interface Skipped {
  day: string;
  appids: number[];
}

/** Fecha local (AAAA-MM-DD): «hoy» es el día de quien usa la app, no el de UTC. */
export function today(now = new Date()) {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

/**
 * «¿Qué juego hoy?» en un clic: el mejor candidato del recomendador, con su porqué y lo que dura, sin pasar por los
 * duelos. «Otro» enseña el siguiente de la lista y «Hoy no me apetece» lo quita hasta mañana.
 */
@Component({
  selector: 'app-today',
  imports: [RouterLink],
  templateUrl: './today.html',
  styleUrl: './today.css',
})
export class Today {
  private readonly api = inject(Api);
  protected readonly store = inject(LibraryStore);

  private readonly scores = signal<Scored[] | null>(null);
  protected readonly error = signal('');
  private readonly skipped = signal<number[]>([]);
  private readonly index = signal(0);

  /** Los candidatos que quedan hoy, de más a menos recomendado, con su juego de la biblioteca. */
  private readonly list = computed(() => {
    const games = new Map(this.store.games().map((g) => [g.appid, g]));
    const skipped = new Set(this.skipped());
    return (this.scores() ?? [])
      .filter((s) => games.has(s.appid) && !skipped.has(s.appid))
      .map((s) => ({ ...s, game: games.get(s.appid)! }));
  });

  protected readonly loading = computed(() => this.scores() === null && !this.error());
  protected readonly empty = computed(() => this.scores() !== null && !this.list().length);
  protected readonly current = computed(() => {
    const list = this.list();
    return list.length ? list[this.index() % list.length] : null;
  });
  /** Cuántos más hay para «Otro» (0 si solo queda este). */
  protected readonly others = computed(() => Math.max(0, this.list().length - 1));

  constructor() {
    // Se pide al abrir la portada y otra vez si se carga otra biblioteca tuya
    effect(() => {
      const steamid = this.store.steamid();
      if (!this.store.editable()) return;
      untracked(() => {
        this.skipped.set(this.readSkipped(steamid));
        void this.load();
      });
    });
  }

  protected async load() {
    this.error.set('');
    this.scores.set(null);
    this.index.set(0);
    try {
      this.scores.set(await this.api.get<Scored[]>('/api/recommendations/backlog'));
    } catch (err) {
      this.error.set(`No he podido calcular qué te recomiendo: ${(err as Error).message}`);
    }
  }

  protected next() {
    this.index.update((i) => (i + 1) % Math.max(1, this.list().length));
  }

  /** Lo quita hasta mañana; se queda en la misma posición, que pasa a ser la del siguiente. */
  protected notToday() {
    const c = this.current();
    if (!c) return;
    this.skipped.update((s) => [...s, c.appid]);
    this.writeSkipped();
    this.index.update((i) => (this.list().length ? i % this.list().length : 0));
  }

  protected hours(g: Game) {
    return (g.minutes / 60).toFixed(1);
  }

  /** "≈ 26 h para pasarlo · te quedan ~11", o '' si no se sabe lo que dura. */
  protected duration(s: Scored, g: Game) {
    if (!s.duration) return '';
    const left = Math.round(s.duration - g.minutes / 60);
    return `≈ ${s.duration} h para pasarlo` + (g.minutes > 0 && left > 0 ? ` · te quedan ~${left}` : '');
  }

  protected hideImage(e: Event) {
    (e.target as HTMLElement).style.visibility = 'hidden';
  }

  private key(steamid = this.store.steamid()) {
    return `sb:today:${steamid}`;
  }

  private readSkipped(steamid: string): number[] {
    try {
      const saved = JSON.parse(localStorage.getItem(this.key(steamid)) || 'null') as Skipped | null;
      return saved?.day === today() && Array.isArray(saved.appids) ? saved.appids : [];
    } catch {
      return [];
    }
  }

  private writeSkipped() {
    try {
      const saved: Skipped = { day: today(), appids: this.skipped() };
      localStorage.setItem(this.key(), JSON.stringify(saved));
    } catch {
      // almacenamiento lleno o bloqueado: el descarte vale mientras no se recargue la página
    }
  }
}

import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { Api, Game, Scored } from '../api';
import { Backlog, CANDIDATE } from '../backlog';
import { rank } from './rank';

const HIDE = new Set(['Singleplayer', 'Multiplayer']); // etiquetas demasiado generales para elegir ánimo
const STOP = Symbol('stop');
/** Juegos que entran en el torneo: los de más afinidad según el servidor (16 → 15 duelos para el primero). */
export const TOP = 16;

/**
 * ¿Qué juego me apetece pasarme ahora? El servidor puntúa los candidatos (etiquetas, horas, reseñas y duelos
 * anteriores) y los mejores se ordenan con duelos de dos en dos.
 */
@Component({
  selector: 'app-picker',
  templateUrl: './picker.html',
})
export class Picker {
  protected readonly top = TOP;
  protected readonly backlog = inject(Backlog);
  private readonly api = inject(Api);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  protected readonly view = signal<'setup' | 'duel'>('setup');
  protected readonly progress = signal('');
  protected readonly loadingTags = signal(false);
  /** Favorecer los juegos a los que les queda poco para acabar (según la duración estimada). */
  protected readonly preferShort = signal(false);
  protected readonly duel = signal<{ a: Game; b: Game; n: number } | null>(null);
  /** Por qué se recomienda cada juego (etiquetas), según la última puntuación del servidor. */
  private readonly reasons = signal<Record<number, string[]>>({});
  /** Cuántos juegos entran en el torneo actual y de cuántos posibles. */
  protected readonly pool = signal<{ size: number; of: number; scored: boolean } | null>(null);
  private choose: ((g: Game) => void) | null = null;
  private stop: ((reason: unknown) => void) | null = null;

  protected readonly candidates = computed(() => {
    this.backlog.version();
    return this.backlog.candidates();
  });

  protected readonly missingTags = computed(() => {
    this.backlog.version();
    return this.backlog.tagTargets().filter((g) => !this.backlog.saved.tags[g.appid]).length;
  });

  protected readonly topTags = computed(() => {
    this.backlog.version();
    const counts: Record<string, number> = {};
    this.candidates().forEach((g) =>
      (this.backlog.saved.tags[g.appid] || []).forEach((t) => (counts[t] = (counts[t] || 0) + 1)),
    );
    return Object.entries(counts)
      .filter(([t]) => !HIDE.has(t))
      .sort((a, b) => b[1] - a[1])
      .slice(0, 14);
  });

  protected readonly queue = computed(() => {
    this.backlog.version();
    const games = this.backlog.games();
    return this.backlog.saved.queue
      .map((id) => games.find((g) => g.appid === id))
      .filter((g): g is Game => !!g && CANDIDATE.includes(this.backlog.statusOf(g)));
  });

  open() {
    this.view.set('setup');
    this.dialog().nativeElement.showModal();
  }

  protected close() {
    this.dialog().nativeElement.close();
  }

  protected stopRun() {
    this.stop?.(STOP);
  }

  protected pick(g: Game) {
    this.choose?.(g);
  }

  protected async loadTags() {
    this.loadingTags.set(true);
    await this.backlog.loadTags((m) => this.progress.set(m));
    this.loadingTags.set(false);
  }

  protected async startRun(tag: string) {
    const saved = this.backlog.saved;
    let pool = this.candidates().filter((g) => !tag || (saved.tags[g.appid] || []).includes(tag));
    shuffle(pool); // orden aleatorio para que los primeros duelos no dependan del orden de la lista
    const of = pool.length;
    const scored = await this.byAffinity(pool);
    if (scored) pool = scored.slice(0, TOP);
    this.pool.set({ size: pool.length, of, scored: !!scored });
    shuffle(pool); // el torneo no depende del orden, pero así los primeros duelos no son siempre los mismos
    saved.queue = [];
    saved.queueTag = tag;
    this.view.set('duel');
    let n = 0;
    const ask = (a: Game, b: Game) => {
      this.duel.set({ a, b, n: ++n });
      return new Promise<Game>((resolve, reject) => {
        this.choose = resolve;
        this.stop = reject;
      });
    };
    try {
      const record = (a: Game, b: Game, w: Game) =>
        this.backlog.recordDuel(a.appid, b.appid, w.appid);
      for await (const g of rank(pool, ask, saved.duels, record)) {
        saved.queue.push(g.appid);
        this.backlog.persist();
      }
    } catch (e) {
      if (e !== STOP) throw e;
    } finally {
      this.choose = this.stop = null;
      this.duel.set(null);
      this.backlog.persist();
      this.view.set('setup');
    }
  }

  /**
   * Ordena el grupo de más a menos afinidad según el servidor. Si el servidor falla, devuelve null y el torneo se
   * hace con todos, como antes.
   */
  private async byAffinity(pool: Game[]): Promise<Game[] | null> {
    this.progress.set('Calculando afinidad…');
    try {
      const scores = await this.api.get<Scored[]>('/api/recommendations/backlog', {
        short: String(this.preferShort()),
      });
      this.progress.set('');
      const pos = new Map(scores.map((s, i) => [s.appid, i]));
      this.reasons.set(Object.fromEntries(scores.map((s) => [s.appid, s.reasons])));
      // los que el servidor no puntúa (p. ej. estado cambiado hace un momento) van al final
      return [...pool].sort((a, b) => (pos.get(a.appid) ?? 1e9) - (pos.get(b.appid) ?? 1e9));
    } catch (err) {
      this.progress.set(`Sin afinidad (${(err as Error).message}): entran todos los juegos.`);
      return null;
    }
  }

  protected hours(g: Game) {
    return (g.minutes / 60).toFixed(1);
  }

  /** "≈ 26 h para pasarlo · te quedan ~11" si se conoce la duración. */
  protected cardDuration(g: Game) {
    const d = this.backlog.durations()[g.appid];
    if (!d) return '';
    const left = Math.round(d.hours - g.minutes / 60);
    return (
      `≈ ${d.hours} h para pasarlo` + (g.minutes > 0 && left > 0 ? ` · te quedan ~${left}` : '')
    );
  }

  protected cardTags(g: Game) {
    return (this.backlog.saved.tags[g.appid] || []).slice(0, 3).join(', ');
  }

  /** "Te encaja por: Roguelike, Deckbuilding" si el servidor ha dado motivos. */
  protected cardReasons(g: Game) {
    return (this.reasons()[g.appid] || []).join(', ');
  }

  protected hideImage(e: Event) {
    (e.target as HTMLElement).style.visibility = 'hidden';
  }
}

function shuffle<T>(list: T[]) {
  for (let i = list.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [list[i], list[j]] = [list[j], list[i]];
  }
}

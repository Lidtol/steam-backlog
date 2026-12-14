import { Component, OnDestroy, computed, inject, signal } from '@angular/core';
import { Api, Game, Scored } from '../api';
import { EnrichmentWatcher } from '../enrichment';
import { CANDIDATE } from '../games';
import { LibraryStore } from '../library-store';
import { SyncService } from '../sync';
import { OwnLibrary } from '../own-library/own-library';
import { rank } from './rank';
import { Roulette } from './roulette';

const HIDE = new Set(['Singleplayer', 'Multiplayer']); // etiquetas demasiado generales para elegir ánimo
const STOP = Symbol('stop');
/** Juegos que entran en el torneo: los de más afinidad según el servidor (16 → 15 duelos para el primero). */
export const TOP = 16;
/** Tiempo que tienes para jugar: texto del selector y horas que se mandan al servidor (null: sin límite). */
export const TIMES: [string, number | null][] = [
  ['Sin límite', null],
  ['Una tarde (≈ 4 h)', 4],
  ['Un fin de semana (≈ 12 h)', 12],
  ['Una semana (≈ 30 h)', 30],
];

/**
 * ¿Qué juego me apetece pasarme ahora? El servidor puntúa los candidatos (etiquetas, horas, reseñas y duelos
 * anteriores) y los mejores se ordenan con duelos de dos en dos. Es la pantalla /que-jugar.
 */
@Component({
  selector: 'app-picker',
  imports: [OwnLibrary, Roulette],
  templateUrl: './picker.html',
  styleUrl: './picker.css',
})
export class Picker implements OnDestroy {
  protected readonly top = TOP;
  protected readonly store = inject(LibraryStore);
  private readonly sync = inject(SyncService);
  private readonly watcher = inject(EnrichmentWatcher);
  private readonly api = inject(Api);

  protected readonly view = signal<'setup' | 'duel'>('setup');
  protected readonly progress = signal('');
  /** Favorecer los juegos a los que les queda poco para acabar (según la duración estimada). */
  protected readonly preferShort = signal(false);
  protected readonly times = TIMES;
  /** Horas que tienes para jugar (null: sin límite). Solo entran los juegos a los que les queda como mucho eso. */
  protected readonly available = signal<number | null>(null);
  protected readonly duel = signal<{ a: Game; b: Game; n: number } | null>(null);
  /** Por qué se recomienda cada juego (etiquetas), según la última puntuación del servidor. */
  private readonly reasons = signal<Record<number, string[]>>({});
  /** Cuántos juegos entran en el torneo actual y de cuántos posibles. */
  protected readonly pool = signal<{ size: number; of: number; scored: boolean } | null>(null);
  private choose: ((g: Game) => void) | null = null;
  private stop: ((reason: unknown) => void) | null = null;

  protected readonly candidates = this.store.candidates;

  /** Cuántos duelos hay respondidos (de este torneo y de los anteriores). */
  protected readonly answered = computed(() => Object.keys(this.store.duels()).length);
  /** Se ha pulsado «Reiniciar duelos» y falta confirmarlo. */
  protected readonly confirmReset = signal(false);
  protected readonly resetMessage = signal('');

  /** Juegos de tu biblioteca que aún esperan etiquetas del servidor (0 si ya no queda ninguno). */
  protected readonly pendingTags = computed(() => this.watcher.enrichment()?.pending ?? 0);

  protected readonly topTags = computed(() => {
    const tags = this.store.tags();
    const counts: Record<string, number> = {};
    this.candidates().forEach((g) =>
      (tags[g.appid] || []).forEach((t) => (counts[t] = (counts[t] || 0) + 1)),
    );
    return Object.entries(counts)
      .filter(([t]) => !HIDE.has(t))
      .sort((a, b) => b[1] - a[1])
      .slice(0, 14);
  });

  protected readonly queue = computed(() => {
    const games = this.store.games();
    return this.store
      .queue()
      .map((id) => games.find((g) => g.appid === id))
      .filter((g): g is Game => !!g && CANDIDATE.includes(this.store.statusOf(g)));
  });

  /** Si sales a otra pantalla a media partida, el torneo se para y la cola se queda como iba. */
  ngOnDestroy() {
    this.stopRun();
  }

  protected stopRun() {
    this.stop?.(STOP);
  }

  protected pick(g: Game) {
    this.choose?.(g);
  }

  protected async startRun(tag: string) {
    const tags = this.store.tags();
    let pool = this.candidates().filter((g) => !tag || (tags[g.appid] || []).includes(tag));
    shuffle(pool); // orden aleatorio para que los primeros duelos no dependan del orden de la lista
    const of = pool.length;
    const scored = await this.byAffinity(pool);
    if (scored) pool = scored.slice(0, TOP);
    if (!pool.length) {
      this.progress.set('Ninguno de esos juegos cabe en el tiempo que tienes. Prueba con más tiempo.');
      return;
    }
    this.pool.set({ size: pool.length, of, scored: !!scored });
    shuffle(pool); // el torneo no depende del orden, pero así los primeros duelos no son siempre los mismos
    this.store.queue.set([]);
    this.store.queueTag.set(tag);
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
      const record = (a: Game, b: Game, w: Game) => this.sync.recordDuel(a.appid, b.appid, w.appid);
      // rank va apuntando las respuestas en su copia de los duelos; las del store las pone recordDuel
      for await (const g of rank(pool, ask, { ...this.store.duels() }, record)) {
        this.store.queue.update((q) => [...q, g.appid]);
      }
    } catch (e) {
      if (e !== STOP) throw e;
    } finally {
      this.choose = this.stop = null;
      this.duel.set(null);
      this.view.set('setup');
    }
  }

  /**
   * Ordena el grupo de más a menos afinidad según el servidor y, si has dicho cuánto tiempo tienes, quita lo que no
   * cabe. Si el servidor falla, devuelve null y el torneo se hace con todos, como antes.
   */
  private async byAffinity(pool: Game[]): Promise<Game[] | null> {
    this.progress.set('Calculando afinidad…');
    try {
      const hours = this.available();
      const scores = await this.api.get<Scored[]>('/api/recommendations/backlog', {
        short: String(this.preferShort()),
        ...(hours ? { hours: String(hours) } : {}),
      });
      this.progress.set('');
      const pos = new Map(scores.map((s, i) => [s.appid, i]));
      this.reasons.set(Object.fromEntries(scores.map((s) => [s.appid, s.reasons])));
      // con tiempo limitado, lo que el servidor no devuelve es que no cabe
      const fits = hours ? pool.filter((g) => pos.has(g.appid)) : pool;
      // los que el servidor no puntúa (p. ej. estado cambiado hace un momento) van al final
      return [...fits].sort((a, b) => (pos.get(a.appid) ?? 1e9) - (pos.get(b.appid) ?? 1e9));
    } catch (err) {
      this.progress.set(`Sin afinidad (${(err as Error).message}): entran todos los juegos.`);
      return null;
    }
  }

  /** Olvida los duelos anteriores (tras confirmarlo): la próxima vez se vuelve a preguntar todo. */
  protected async resetDuels() {
    this.confirmReset.set(false);
    const n = this.answered();
    this.resetMessage.set(
      (await this.sync.resetDuels())
        ? `Olvidados ${n} ${n === 1 ? 'duelo' : 'duelos'}: el próximo torneo empieza de cero.`
        : 'No se han podido reiniciar los duelos. Inténtalo otra vez.',
    );
  }

  protected hours(g: Game) {
    return (g.minutes / 60).toFixed(1);
  }

  /** "≈ 26 h para pasarlo · te quedan ~11" si se conoce la duración. */
  protected cardDuration(g: Game) {
    const d = this.store.durations()[g.appid];
    if (!d) return '';
    const left = Math.round(d.hours - g.minutes / 60);
    return (
      `≈ ${d.hours} h para pasarlo` + (g.minutes > 0 && left > 0 ? ` · te quedan ~${left}` : '')
    );
  }

  protected cardTags(g: Game) {
    return (this.store.tags()[g.appid] || []).slice(0, 3).join(', ');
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

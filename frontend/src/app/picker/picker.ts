import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { Game } from '../api';
import { Backlog, CANDIDATE } from '../backlog';
import { rank } from './rank';

const HIDE = new Set(['Singleplayer', 'Multiplayer']); // etiquetas demasiado generales para elegir ánimo
const STOP = Symbol('stop');

/** ¿Qué juego me apetece pasarme ahora? Ordena los candidatos con duelos de dos en dos. */
@Component({
  selector: 'app-picker',
  templateUrl: './picker.html',
})
export class Picker {
  protected readonly backlog = inject(Backlog);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  protected readonly view = signal<'setup' | 'duel'>('setup');
  protected readonly progress = signal('');
  protected readonly loadingTags = signal(false);
  protected readonly duel = signal<{ a: Game; b: Game; n: number } | null>(null);
  private choose: ((g: Game) => void) | null = null;
  private stop: ((reason: unknown) => void) | null = null;

  protected readonly candidates = computed(() => {
    this.backlog.version();
    return this.backlog.candidates();
  });

  protected readonly missingTags = computed(() => {
    this.backlog.version();
    return this.candidates().filter((g) => !this.backlog.saved.tags[g.appid]).length;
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
    const pool = this.candidates().filter((g) => !tag || (saved.tags[g.appid] || []).includes(tag));
    for (let i = pool.length - 1; i > 0; i--) {
      // orden aleatorio para que los primeros duelos no dependan del orden de la lista
      const j = Math.floor(Math.random() * (i + 1));
      [pool[i], pool[j]] = [pool[j], pool[i]];
    }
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
      for await (const g of rank(pool, ask, saved.duels, () => this.backlog.persist())) {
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

  protected hours(g: Game) {
    return (g.minutes / 60).toFixed(1);
  }

  protected cardTags(g: Game) {
    return (this.backlog.saved.tags[g.appid] || []).slice(0, 3).join(', ');
  }

  protected hideImage(e: Event) {
    (e.target as HTMLElement).style.visibility = 'hidden';
  }
}

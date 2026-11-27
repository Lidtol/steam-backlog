import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { Game } from '../api';
import { Backlog, Status, ago } from '../backlog';

/** Respuesta dada a un juego, para poder deshacerla. `previous`: estado manual que tenía antes (si tenía). */
interface Answer {
  game: Game;
  previous: Status | undefined;
}

/**
 * Repasar mis juegos: enseña uno a uno los juegos con horas que aún no has clasificado y pregunta si te lo has
 * pasado. Si no, por qué: lo sigues jugando, lo abandonaste o no tiene final (MMO, solo multijugador...).
 */
@Component({
  selector: 'app-review',
  templateUrl: './review.html',
  styleUrl: './review.css',
})
export class Review {
  protected readonly backlog = inject(Backlog);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  /** Juegos de esta ronda (se fija al abrir, para que no cambie mientras respondes). */
  protected readonly queue = signal<Game[]>([]);
  protected readonly index = signal(0);
  /** Segundo paso: has dicho que no te lo has pasado y falta el motivo. */
  protected readonly askWhy = signal(false);
  private readonly answers = signal<Answer[]>([]);

  protected readonly current = computed(() => this.queue()[this.index()] ?? null);
  protected readonly canUndo = computed(() => this.answers().length > 0 || this.askWhy());
  /** Cuántos has clasificado en esta ronda (los saltados no cuentan). */
  protected readonly answered = computed(() => this.answers().length);
  /** Los que siguen sin clasificar (los saltados de esta ronda y cualquier otro). */
  protected readonly remaining = computed(() => {
    this.backlog.version();
    return this.backlog.toReview().length;
  });

  /** Pista con lo que ya se sabe del juego actual. */
  protected readonly hint = computed(() => {
    this.backlog.version();
    const g = this.current();
    if (!g) return '';
    const when = ago(g.lastPlayed);
    return [this.achievementHint(g), when ? `Última partida: ${when}.` : '']
      .filter(Boolean)
      .join(' ');
  });

  private achievementHint(g: Game) {
    const a = this.backlog.achievements(g.appid);
    const store = this.backlog.endless(g.appid);
    if (store) return `Parece un juego sin final${store.reason ? ` (${store.reason})` : ''}.`;
    if (a && a.total > 0 && a.unlocked === a.total) return 'Tienes todos los logros.';
    if (a && a.total > 0) return `Logros: ${a.unlocked}/${a.total}.`;
    return '';
  }

  open() {
    this.start();
    this.dialog().nativeElement.showModal();
  }

  /** Prepara una ronda nueva con los juegos que faltan por clasificar. */
  start() {
    this.queue.set(this.backlog.toReview());
    this.index.set(0);
    this.askWhy.set(false);
    this.answers.set([]);
  }

  protected close() {
    this.dialog().nativeElement.close();
  }

  protected finished() {
    this.answer('pasado');
  }

  protected notFinished() {
    this.askWhy.set(true);
  }

  /** Guarda el estado del juego actual y pasa al siguiente. */
  protected answer(status: Status) {
    const game = this.current();
    if (!game) return;
    this.answers.update((list) => [
      ...list,
      { game, previous: this.backlog.saved.status[game.appid] },
    ]);
    this.backlog.setStatus(game.appid, status);
    this.next();
  }

  protected skip() {
    this.next();
  }

  /** Vuelve atrás: del motivo a la primera pregunta, o deshace la última respuesta. */
  protected undo() {
    if (this.askWhy()) {
      this.askWhy.set(false);
      return;
    }
    const last = this.answers().at(-1);
    if (!last) return;
    this.answers.update((list) => list.slice(0, -1));
    if (last.previous) this.backlog.setStatus(last.game.appid, last.previous);
    else this.backlog.clearStatus(last.game.appid);
    // vuelve a la posición de ese juego (puede haber saltados entre medias)
    this.index.set(this.queue().indexOf(last.game));
  }

  private next() {
    this.askWhy.set(false);
    this.index.update((i) => i + 1);
  }

  protected hours(g: Game) {
    return (g.minutes / 60).toFixed(1);
  }

  protected hideImage(e: Event) {
    (e.target as HTMLElement).style.visibility = 'hidden';
  }
}

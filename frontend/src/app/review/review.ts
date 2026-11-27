import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { Game } from '../api';
import { Backlog, Status, ago } from '../backlog';

/** Respuesta dada a un juego, para poder deshacerla. `previous`: estado manual que tenía antes (si tenía). */
interface Answer {
  game: Game;
  previous: Status | undefined;
}

/** Respuesta a «¿Te lo has pasado?» con un gesto o una flecha. */
export type Swipe = 'si' | 'no';

/** Píxeles que hay que arrastrar la tarjeta para que cuente: menos es un toque o un arrastre sin querer. */
export const SWIPE_THRESHOLD = 100;
/** Lo que dura la tarjeta saliendo de la pantalla (igual que la transición de review.css). */
const LEAVE_MS = 250;

/** A la derecha, sí; a la izquierda, no; si no llega al umbral, nada (la tarjeta vuelve a su sitio). */
export function swipeDecision(dx: number): Swipe | null {
  if (dx >= SWIPE_THRESHOLD) return 'si';
  if (dx <= -SWIPE_THRESHOLD) return 'no';
  return null;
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

  /** Arrastre en curso: X donde empezó (null si no se está arrastrando) y cuánto se ha movido. */
  private dragStart: number | null = null;
  protected readonly dragX = signal(0);
  /** La tarjeta está saliendo hacia un lado; mientras tanto no se aceptan más respuestas. */
  protected readonly leaving = signal<Swipe | null>(null);
  /** Al soltar antes del umbral, la tarjeta vuelve con transición (al arrastrar sigue al dedo sin ella). */
  protected readonly returning = signal(false);

  /** Hacia dónde va la tarjeta y con cuánta seguridad, para el sello «Sí»/«No» que aparece encima. */
  protected readonly stamp = computed(() => {
    const leaving = this.leaving();
    if (leaving) return { side: leaving, opacity: 1 };
    const dx = this.dragX();
    if (Math.abs(dx) < 10) return null;
    return {
      side: (dx > 0 ? 'si' : 'no') as Swipe,
      opacity: Math.min(1, Math.abs(dx) / SWIPE_THRESHOLD),
    };
  });

  protected readonly cardTransform = computed(() => {
    const leaving = this.leaving();
    if (leaving)
      return `translateX(${leaving === 'si' ? 150 : -150}%) rotate(${leaving === 'si' ? 12 : -12}deg)`;
    const dx = this.dragX();
    // un poco de giro, como una carta que se aparta con el dedo
    return dx ? `translateX(${dx}px) rotate(${dx / 20}deg)` : '';
  });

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

  /** Solo en la primera pregunta: la del motivo tiene tres respuestas y se contesta con botones. */
  private canSwipe() {
    return !!this.current() && !this.askWhy() && !this.leaving();
  }

  protected onDown(e: PointerEvent) {
    if (!this.canSwipe()) return;
    // capturar el puntero: si el dedo sale de la tarjeta, se sigue arrastrando
    (e.currentTarget as HTMLElement).setPointerCapture?.(e.pointerId);
    this.dragStart = e.clientX;
    this.returning.set(false);
  }

  protected onMove(e: PointerEvent) {
    if (this.dragStart === null) return;
    this.dragX.set(e.clientX - this.dragStart);
  }

  protected onUp(e: PointerEvent) {
    if (this.dragStart === null) return;
    const decision = swipeDecision(e.clientX - this.dragStart);
    this.dragStart = null;
    if (decision) {
      this.swipe(decision);
    } else {
      this.returning.set(true);
      this.dragX.set(0);
    }
  }

  /** El navegador se queda el gesto (por ejemplo, para desplazar en vertical): la tarjeta vuelve. */
  protected onCancel() {
    this.dragStart = null;
    this.returning.set(true);
    this.dragX.set(0);
  }

  /** Las flechas hacen lo mismo que el gesto, para quien repasa con el teclado. */
  protected onKey(e: KeyboardEvent) {
    if (!this.canSwipe()) return;
    if (e.key === 'ArrowRight') this.swipe('si');
    else if (e.key === 'ArrowLeft') this.swipe('no');
    else return;
    e.preventDefault();
  }

  /**
   * «Sí» saca la tarjeta por la derecha y, al terminar la animación, pasa al siguiente juego.
   * «No» todavía no responde (falta el motivo): la tarjeta vuelve a su sitio y sale la pregunta.
   */
  private swipe(decision: Swipe) {
    if (decision === 'no') {
      this.returning.set(true);
      this.dragX.set(0);
      this.notFinished();
      return;
    }
    const respond = () => {
      this.leaving.set(null);
      this.returning.set(false);
      this.dragX.set(0);
      this.finished();
    };
    if (globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches) {
      respond();
      return;
    }
    this.leaving.set('si');
    setTimeout(respond, LEAVE_MS);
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

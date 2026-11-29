import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { Game } from '../api';
import { Status, ago } from '../games';
import { LibraryStore } from '../library-store';
import { SyncService } from '../sync';

/** Respuesta dada a un juego, para poder deshacerla. `previous`: estado manual que tenía antes (si tenía). */
interface Answer {
  game: Game;
  previous: Status | undefined;
}

/** Respuesta a «¿Te lo has pasado?» con un gesto o una flecha. */
export type Swipe = 'si' | 'no';
type Reason = 'jugando' | 'abandonado' | 'sin_final';
/** Hacia dónde sale la tarjeta. */
type Fly = 'left' | 'right' | 'down';
/** Dónde va el sello: en la parte de la tarjeta que queda a la vista al moverse. */
type StampAt = 'left' | 'right' | 'center';

/** Píxeles que hay que arrastrar la tarjeta para que cuente: menos es un toque o un arrastre sin querer. */
export const SWIPE_THRESHOLD = 100;
/** Lo que dura la tarjeta saliendo de la pantalla (igual que la transición de review.css). */
const LEAVE_MS = 250;

const FLY_OUT: Record<Fly, string> = {
  right: 'translateX(150%) rotate(12deg)',
  left: 'translateX(-150%) rotate(-12deg)',
  down: 'translateY(120%) rotate(4deg)',
};
/** Si la tarjeta sale hacia un lado, el sello va en el contrario, que es el que se sigue viendo. */
const STAMP_AT: Record<Fly, StampAt> = { right: 'left', left: 'right', down: 'center' };
/** «No» todavía no responde (falta el motivo): la tarjeta se aparta a la izquierda y vuelve. */
const NUDGE_LEFT = 'translateX(-35%) rotate(-8deg)';

/** Flechas de la pregunta del motivo, en el mismo orden que los botones. */
export const REASON_KEYS: Record<string, { status: Reason; fly: Fly }> = {
  ArrowLeft: { status: 'jugando', fly: 'left' },
  ArrowDown: { status: 'abandonado', fly: 'down' },
  ArrowRight: { status: 'sin_final', fly: 'right' },
};

/** Texto del sello y color del estado que se guardará (las variables de styles.css). */
const STAMPS: Record<Swipe | Reason, { text: string; color: string }> = {
  si: { text: 'Sí', color: 'pasado' },
  no: { text: 'No', color: 'abandonado' },
  jugando: { text: 'Jugando', color: 'jugando' },
  abandonado: { text: 'Abandonado', color: 'abandonado' },
  sin_final: { text: 'Sin final', color: 'sin_final' },
};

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
  private readonly store = inject(LibraryStore);
  private readonly sync = inject(SyncService);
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
  /** Animación en curso (con flecha o al soltar): mientras dura no se aceptan más respuestas. */
  protected readonly motion = signal<{
    transform: string;
    stamp: Swipe | Reason;
    at: StampAt;
  } | null>(null);
  /** La tarjeta vuelve a su sitio con transición (al arrastrar sigue al dedo sin ella). */
  protected readonly returning = signal(false);

  /** Sello que dice qué vas a responder: fijo durante la animación, o según cuánto has arrastrado. */
  protected readonly stamp = computed(() => {
    const m = this.motion();
    if (m) return { ...STAMPS[m.stamp], at: m.at, opacity: 1 };
    const dx = this.dragX();
    if (Math.abs(dx) < 10) return null;
    return {
      ...STAMPS[dx > 0 ? 'si' : 'no'],
      at: (dx > 0 ? 'left' : 'right') as StampAt,
      opacity: Math.min(1, Math.abs(dx) / SWIPE_THRESHOLD),
    };
  });

  protected readonly cardTransform = computed(() => {
    const m = this.motion();
    if (m) return m.transform;
    const dx = this.dragX();
    // un poco de giro, como una carta que se aparta con el dedo
    return dx ? `translateX(${dx}px) rotate(${dx / 20}deg)` : '';
  });

  protected readonly current = computed(() => this.queue()[this.index()] ?? null);
  protected readonly canUndo = computed(() => this.answers().length > 0 || this.askWhy());
  /** Cuántos has clasificado en esta ronda (los saltados no cuentan). */
  protected readonly answered = computed(() => this.answers().length);
  /** Los que siguen sin clasificar (los saltados de esta ronda y cualquier otro). */
  protected readonly remaining = computed(() => this.store.toReview().length);

  /** Pista con lo que ya se sabe del juego actual. */
  protected readonly hint = computed(() => {
    const g = this.current();
    if (!g) return '';
    const when = ago(g.lastPlayed);
    return [this.achievementHint(g), when ? `Última partida: ${when}.` : '']
      .filter(Boolean)
      .join(' ');
  });

  private achievementHint(g: Game) {
    const a = this.store.achievements(g.appid);
    const store = this.store.endless(g.appid);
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
    this.queue.set(this.store.toReview());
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
      { game, previous: this.store.status()[game.appid] },
    ]);
    this.sync.setStatus(game.appid, status);
    this.next();
  }

  /** El gesto, solo en la primera pregunta: la del motivo tiene tres respuestas (flechas o botones). */
  private canSwipe() {
    return !!this.current() && !this.askWhy() && !this.motion();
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

  /**
   * Flechas, con la misma animación que el gesto. Primera pregunta: → sí, ← no.
   * Pregunta del motivo: ← lo sigo jugando, ↓ abandonado, → no tiene final.
   */
  protected onKey(e: KeyboardEvent) {
    if (!this.current() || this.motion()) return;
    if (this.askWhy()) {
      const reason = REASON_KEYS[e.key];
      if (!reason) return;
      this.animate(FLY_OUT[reason.fly], reason.status, STAMP_AT[reason.fly], false, () =>
        this.answer(reason.status),
      );
    } else if (e.key === 'ArrowRight') this.swipe('si');
    else if (e.key === 'ArrowLeft') this.swipe('no');
    else return;
    e.preventDefault(); // que ↓ no desplace el diálogo
  }

  /**
   * «Sí» saca la tarjeta por la derecha y pasa al siguiente juego.
   * «No» todavía no responde (falta el motivo): la tarjeta se aparta, vuelve y sale la pregunta.
   */
  private swipe(decision: Swipe) {
    if (decision === 'si') this.animate(FLY_OUT.right, 'si', 'left', false, () => this.finished());
    else this.animate(NUDGE_LEFT, 'no', 'right', true, () => this.notFinished());
  }

  /**
   * Mueve la tarjeta con su sello y, al acabar la transición, responde. `back`: vuelve a su sitio
   * animada (con «No»); si no, la tarjeta ya está fuera y la del siguiente juego aparece sin más.
   * Con movimiento reducido responde al momento.
   */
  private animate(
    transform: string,
    stamp: Swipe | Reason,
    at: StampAt,
    back: boolean,
    respond: () => void,
  ) {
    const finish = () => {
      this.motion.set(null);
      this.returning.set(back);
      this.dragX.set(0);
      respond();
    };
    if (globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches) {
      finish();
      return;
    }
    this.motion.set({ transform, stamp, at });
    setTimeout(finish, LEAVE_MS);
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
    if (last.previous) this.sync.setStatus(last.game.appid, last.previous);
    else this.sync.clearStatus(last.game.appid);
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

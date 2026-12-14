import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { Api, Game } from '../api';
import { LibraryStore } from '../library-store';

/** Lo que devuelve GET /api/recommendations/like para cada juego parecido. */
export interface LikeThisMatch {
  appid: number;
  similarity: number;
  shared: string[];
}

/**
 * «Parecidos a este»: diálogo con los juegos de tu backlog cuyas etiquetas más se parecen a las de uno de la tabla.
 * Se abre desde la fila del juego, solo en tu biblioteca.
 */
@Component({
  selector: 'app-like-this',
  templateUrl: './like-this.html',
  styleUrl: './like-this.css',
})
export class LikeThis {
  private readonly api = inject(Api);
  private readonly store = inject(LibraryStore);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  protected readonly game = signal<Game | null>(null);
  protected readonly matches = signal<LikeThisMatch[] | null>(null);
  protected readonly error = signal('');
  /** Los parecidos con su juego de la biblioteca (los que ya no estén cargados no salen). */
  protected readonly rows = computed(() => {
    const games = new Map(this.store.games().map((g) => [g.appid, g]));
    return (this.matches() ?? [])
      .filter((m) => games.has(m.appid))
      .map((m) => ({ ...m, game: games.get(m.appid)!, percent: Math.round(m.similarity * 100) }));
  });

  async open(game: Game) {
    this.game.set(game);
    this.matches.set(null);
    this.error.set('');
    this.dialog().nativeElement.showModal();
    try {
      const matches = await this.api.get<LikeThisMatch[]>('/api/recommendations/like', {
        appid: String(game.appid),
      });
      if (this.game() === game) this.matches.set(matches);
    } catch (err) {
      if (this.game() === game) this.error.set(`No he podido buscar parecidos: ${(err as Error).message}`);
    }
  }

  close() {
    this.dialog().nativeElement.close();
  }
}

import { Component, effect, inject, signal, untracked } from '@angular/core';
import { Api, SimilarResult, Suggestion, SuggestionSource } from '../api';
import { LibraryStore } from '../library-store';
import { OwnLibrary } from '../own-library/own-library';

/**
 * Última recomendación calculada y para quién. Va fuera del componente porque la pantalla se destruye al salir de
 * ella: así volver a /descubrir no repite el cálculo, que la primera vez puede tardar. Se pierde al recargar o al
 * cerrar sesión (que recarga la página), y «Actualizar» lo vuelve a pedir.
 */
let last: { steamid: string; result: SimilarResult } | null = null;

/**
 * ¿Qué juegos me recomiendas? Juegos que no tienes: los que han jugado (muchas horas) los perfiles más parecidos al
 * tuyo (tus amigos de Steam y los demás perfiles cargados en la app) y los del catálogo cuyas etiquetas encajan con
 * lo que juegas. Lo calcula el servidor; cada juego dice de dónde sale. Es la pantalla /descubrir.
 */
@Component({
  selector: 'app-similar',
  imports: [OwnLibrary],
  templateUrl: './similar.html',
  styleUrl: './similar.css',
})
export class Similar {
  private readonly api = inject(Api);
  protected readonly store = inject(LibraryStore);

  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly result = signal<SimilarResult | null>(last?.result ?? null);
  /** Tus «me gusta» y «no me interesa» (appid → like o dislike). */
  protected readonly opinions = signal<Record<number, 'like' | 'dislike'>>({});
  /** El último que has quitado con «No me interesa», para poder deshacerlo. */
  protected readonly removed = signal<{ game: Suggestion; index: number } | null>(null);
  protected readonly feedbackError = signal('');

  constructor() {
    // en cuanto tu biblioteca esté cargada (al recargar en /descubrir tarda un momento), salvo que ya se calculara
    effect(() => {
      if (this.store.editable() && last?.steamid !== this.store.steamid())
        untracked(() => void this.refresh());
    });
  }

  protected async refresh() {
    const steamid = this.store.steamid();
    this.loading.set(true);
    this.error.set('');
    this.removed.set(null);
    void this.loadOpinions();
    try {
      const result = await this.api.get<SimilarResult>('/api/recommendations/similar');
      if (steamid !== this.store.steamid()) return;
      this.result.set(result);
      last = { steamid, result };
    } catch (err) {
      this.error.set((err as Error).message);
    } finally {
      this.loading.set(false);
    }
  }

  /** Sin ellas solo se pierde que «Me gusta» salga marcado: la lista se ve igual. */
  private async loadOpinions() {
    try {
      this.opinions.set(await this.api.get<Record<number, 'like' | 'dislike'>>('/api/feedback'));
    } catch {
      this.opinions.set({});
    }
  }

  /** «Me gusta»: lo marca o, si ya lo estaba, lo desmarca. Cuenta para las próximas recomendaciones. */
  protected async like(s: Suggestion) {
    const was = this.opinions()[s.appid];
    const now = was === 'like' ? '' : 'like';
    this.setOpinion(s.appid, now);
    if (!(await this.save(s.appid, now))) this.setOpinion(s.appid, was ?? '');
  }

  /** «No me interesa»: lo quita de la lista y no volverá a recomendarse (se puede deshacer). */
  protected async dislike(s: Suggestion) {
    const r = this.result();
    if (!r) return;
    const index = r.games.findIndex((g) => g.appid === s.appid);
    this.setGames(r.games.filter((g) => g.appid !== s.appid));
    this.setOpinion(s.appid, 'dislike');
    this.removed.set({ game: s, index });
    if (!(await this.save(s.appid, 'dislike'))) this.restore(); // no llegó a guardarse: nada que deshacer allí
  }

  /** Deshace el último «No me interesa»: vuelve a su sitio y se quita la opinión. */
  protected async undo() {
    const game = this.restore();
    if (game) await this.save(game.appid, '');
  }

  /** Vuelve a poner en la lista el último quitado (solo aquí, sin tocar el servidor). */
  private restore(): Suggestion | null {
    const removed = this.removed();
    const r = this.result();
    if (!removed || !r) return null;
    this.removed.set(null);
    const games = [...r.games];
    games.splice(Math.min(removed.index, games.length), 0, removed.game);
    this.setGames(games);
    this.setOpinion(removed.game.appid, '');
    return removed.game;
  }

  private async save(appid: number, opinion: string) {
    try {
      await this.api.put('/api/feedback', { opinion }, { appid: String(appid) });
      this.feedbackError.set('');
      return true;
    } catch (err) {
      this.feedbackError.set(`No se ha podido guardar tu opinión: ${(err as Error).message}`);
      return false;
    }
  }

  private setOpinion(appid: number, opinion: 'like' | 'dislike' | '') {
    this.opinions.update(({ [appid]: _, ...rest }) => (opinion ? { ...rest, [appid]: opinion } : rest));
  }

  /** Cambia la lista que se ve y la guardada para volver a la pantalla. */
  private setGames(games: Suggestion[]) {
    const r = this.result();
    if (!r) return;
    const result = { ...r, games };
    this.result.set(result);
    if (last?.steamid === this.store.steamid()) last = { ...last, result };
  }

  protected players(s: Suggestion) {
    return s.players === 1 ? '1 perfil parecido' : `${s.players} perfiles parecidos`;
  }

  protected hours(s: Suggestion) {
    return s.hours >= 10 ? Math.round(s.hours) : s.hours.toFixed(1);
  }

  protected because(s: Suggestion) {
    return becauseText(s.because ?? []);
  }

  protected source(s: Suggestion) {
    return sourceText(s.source);
  }

  protected tags(s: Suggestion) {
    return tagsText(s.tags ?? []);
  }

  protected hideImage(e: Event) {
    (e.target as HTMLElement).style.visibility = 'hidden';
  }
}

/** «Porque se parece a Hades y Dead Cells», o '' si el servidor no ha encontrado a qué se parece. */
export function becauseText(names: string[]) {
  if (!names.length) return '';
  const list = names.length === 1 ? names[0] : `${names.slice(0, -1).join(', ')} y ${names.at(-1)}`;
  return `Porque se parece a ${list}`;
}

/** Etiqueta corta del origen de una recomendación. */
export function sourceText(source: SuggestionSource) {
  return source === 'vecinos' ? 'Perfiles parecidos' : 'Por lo que juegas';
}

/** «Encaja con: Roguelike, Acción y Difícil», o '' si no hay etiquetas. */
export function tagsText(tags: string[]) {
  if (!tags.length) return '';
  const list = tags.length === 1 ? tags[0] : `${tags.slice(0, -1).join(', ')} y ${tags.at(-1)}`;
  return `Encaja con: ${list}`;
}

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

import { Component, inject, signal } from '@angular/core';
import { Api } from '../api';
import { LibraryStore } from '../library-store';
import { OwnLibrary } from '../own-library/own-library';

/** Lo que devuelve GET /api/recommendations/compare. */
export interface Comparison {
  steamid: string;
  /** De 0 a 100. */
  compatibility: number;
  commonCount: number;
  common: { appid: number; name: string; myHours: number; theirHours: number }[];
  forYou: { appid: number; name: string; theirHours: number; reasons: string[] }[];
}

/**
 * Comparar tu biblioteca con la de otro perfil público: cuánto os parecéis, qué tenéis en común y qué juegos suyos
 * te encajarían. El parecido es el mismo que usa el recomendador para buscar perfiles parecidos al tuyo. Es la
 * pantalla /comparar.
 */
@Component({
  selector: 'app-compare',
  imports: [OwnLibrary],
  templateUrl: './compare.html',
  styleUrl: './compare.css',
})
export class Compare {
  private readonly api = inject(Api);
  protected readonly store = inject(LibraryStore);

  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly result = signal<Comparison | null>(null);
  /** Cómo se escribió el perfil, para el título de los resultados. */
  protected readonly who = signal('');

  protected async compare(q: string) {
    q = q.trim();
    if (!q || this.loading()) return;
    this.loading.set(true);
    this.error.set('');
    this.result.set(null);
    try {
      const { steamid } = await this.api.get<{ steamid: string }>('/api/resolve', { q });
      const result = await this.api.get<Comparison>('/api/recommendations/compare', { steamid });
      this.who.set(q);
      this.result.set(result);
    } catch (err) {
      this.error.set((err as Error).message);
    } finally {
      this.loading.set(false);
    }
  }

  /** Cómo de compatibles sois, en palabras: el número solo no dice si 30 % es mucho o poco. */
  protected verdict(c: number) {
    if (c >= 60) return 'Muy parecidos: jugáis a lo mismo y le echáis horas parecidas.';
    if (c >= 30) return 'Bastante parecidos: compartís unos cuantos juegos importantes.';
    if (c > 0) return 'Poco parecidos: algo compartís, pero cada uno va por su lado.';
    return 'Nada parecidos: no tenéis juegos jugados en común.';
  }
}

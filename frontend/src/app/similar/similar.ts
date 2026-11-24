import { Component, ElementRef, inject, signal, viewChild } from '@angular/core';
import { Api, SimilarResult, Suggestion } from '../api';
import { Backlog } from '../backlog';

/**
 * ¿Qué juegos me recomiendas? Juegos que no tienes y que han jugado (muchas horas) los perfiles más parecidos al
 * tuyo: tus amigos de Steam y los demás perfiles cargados en la app. Lo calcula el servidor.
 */
@Component({
  selector: 'app-similar',
  templateUrl: './similar.html',
})
export class Similar {
  private readonly api = inject(Api);
  private readonly backlog = inject(Backlog);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly result = signal<SimilarResult | null>(null);
  /** Perfil para el que se calculó `result`, para no repetir la consulta al reabrir. */
  private resultFor = '';

  open() {
    this.dialog().nativeElement.showModal();
    if (this.resultFor !== this.backlog.steamid) void this.refresh();
  }

  protected close() {
    this.dialog().nativeElement.close();
  }

  protected async refresh() {
    const steamid = this.backlog.steamid;
    this.loading.set(true);
    this.error.set('');
    try {
      const result = await this.api.get<SimilarResult>('/api/recommendations/similar');
      if (steamid !== this.backlog.steamid) return;
      this.result.set(result);
      this.resultFor = steamid;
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

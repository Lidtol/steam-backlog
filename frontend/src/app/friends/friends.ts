import { Component, ElementRef, inject, output, signal, viewChild } from '@angular/core';
import { Api, Friend } from '../api';
import { Backlog } from '../backlog';

/**
 * Tus amigos de Steam, primero los que más juegos comparten contigo. Al elegir uno se carga su biblioteca con la
 * misma carga que la del buscador: el diálogo solo avisa a App de a quién se quiere ver.
 */
@Component({
  selector: 'app-friends',
  templateUrl: './friends.html',
})
export class Friends {
  private readonly api = inject(Api);
  private readonly backlog = inject(Backlog);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  /** SteamID del amigo cuya biblioteca se quiere ver. */
  readonly pick = output<string>();

  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly friends = signal<Friend[] | null>(null);
  /** Perfil para el que se pidió la lista, para no repetir la consulta al reabrir. */
  private friendsFor = '';

  open() {
    this.dialog().nativeElement.showModal();
    if (this.friendsFor !== this.backlog.steamid) void this.refresh();
  }

  protected close() {
    this.dialog().nativeElement.close();
  }

  protected async refresh() {
    const steamid = this.backlog.steamid;
    this.loading.set(true);
    this.error.set('');
    try {
      const friends = await this.api.get<Friend[]>('/api/friends');
      if (steamid !== this.backlog.steamid) return;
      this.friends.set(friends);
      this.friendsFor = steamid;
    } catch (err) {
      this.error.set((err as Error).message);
    } finally {
      this.loading.set(false);
    }
  }

  protected choose(f: Friend) {
    this.close();
    this.pick.emit(f.steamid);
  }

  protected text(f: Friend) {
    return friendText(f);
  }

  protected name(f: Friend) {
    return f.name || f.steamid;
  }

  protected hideImage(e: Event) {
    (e.target as HTMLElement).style.visibility = 'hidden';
  }
}

/** «12 juegos · 5 en común», o por qué no se pueden ver sus juegos. */
export function friendText(f: Pick<Friend, 'games' | 'common'>) {
  if (f.games === null) return 'Aún no he descargado su biblioteca';
  if (f.games === 0) return 'Biblioteca privada';
  const games = f.games === 1 ? '1 juego' : `${f.games} juegos`;
  return f.common ? `${games} · ${f.common} en común` : `${games} · ninguno en común`;
}

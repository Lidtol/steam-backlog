import { provideHttpClient } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { Backlog } from './backlog';

describe('Backlog', () => {
  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [provideHttpClient()] });
  });

  afterEach(() => localStorage.clear());

  it('sin caché empieza vacío', () => {
    const backlog = TestBed.inject(Backlog);
    expect(backlog.loadedAt()).toBeNull();
    expect(backlog.games()).toEqual([]);
  });

  it('al recargar recupera la última biblioteca descargada y lo guardado del usuario', () => {
    const games = [
      { appid: 1, name: 'Poco jugado', minutes: 5 },
      { appid: 2, name: 'Muy jugado', minutes: 500 },
    ];
    localStorage.setItem(
      'sb:last',
      JSON.stringify({ q: 'alguien', steamid: '123', games, at: 1000 }),
    );
    localStorage.setItem('sb:123', JSON.stringify({ status: { 1: 'pasado' } }));

    const backlog = TestBed.inject(Backlog);
    expect(backlog.steamid).toBe('123');
    expect(backlog.lastQuery).toBe('alguien');
    expect(backlog.loadedAt()).toBe(1000);
    expect(backlog.games().map((g) => g.appid)).toEqual([2, 1]);
    expect(backlog.statusOf(games[0])).toBe('pasado');
  });

  it('ignora una caché corrupta', () => {
    localStorage.setItem('sb:last', '{no es json');
    const backlog = TestBed.inject(Backlog);
    expect(backlog.loadedAt()).toBeNull();
  });
});

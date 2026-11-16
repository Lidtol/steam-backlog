import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Backlog } from './backlog';

const flush = () => new Promise((r) => setTimeout(r));

describe('Backlog', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    localStorage.clear();
  });

  const games = [
    { appid: 1, name: 'Poco jugado', minutes: 5 },
    { appid: 2, name: 'Muy jugado', minutes: 500 },
  ];

  function cached(saved: object) {
    localStorage.setItem(
      'sb:last',
      JSON.stringify({ q: 'alguien', steamid: '123', games, at: 1000 }),
    );
    localStorage.setItem('sb:123', JSON.stringify(saved));
  }

  it('sin caché empieza vacío y no llama al servidor', () => {
    const backlog = TestBed.inject(Backlog);
    expect(backlog.loadedAt()).toBeNull();
    expect(backlog.games()).toEqual([]);
  });

  it('al recargar recupera la última biblioteca y sincroniza estados y duelos con el servidor', async () => {
    cached({ status: { 1: 'pasado' }, duels: { '1|2': 2 } });
    const backlog = TestBed.inject(Backlog);
    expect(backlog.steamid).toBe('123');
    expect(backlog.lastQuery).toBe('alguien');
    expect(backlog.loadedAt()).toBe(1000);
    expect(backlog.games().map((g) => g.appid)).toEqual([2, 1]);
    expect(backlog.statusOf(games[0])).toBe('pasado'); // al instante, antes de que responda el servidor

    const req = http.expectOne((r) => r.url === '/api/state' && r.params.get('steamid') === '123');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ status: { 1: 'pasado' }, duels: { '1|2': 2 } });
    // el servidor ya tenía otro estado para el juego 1 y gana; además trae uno del juego 2
    req.flush({ status: { 1: 'abandonado', 2: 'jugando' }, duels: { '1|2': 2 } });
    await flush();

    expect(backlog.statusOf(games[0])).toBe('abandonado');
    expect(backlog.statusOf(games[1])).toBe('jugando');
    expect(JSON.parse(localStorage.getItem('sb:123')!).status).toEqual({
      1: 'abandonado',
      2: 'jugando',
    });
  });

  it('guarda estados y duelos en el servidor y avisa si falla', async () => {
    cached({});
    const backlog = TestBed.inject(Backlog);
    http.expectOne('/api/state?steamid=123').flush({ status: {}, duels: {} });
    await flush();

    backlog.setStatus(1, 'jugando');
    const put = http.expectOne('/api/status?steamid=123&appid=1');
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual({ status: 'jugando' });
    put.flush({ status: 'jugando' });

    backlog.saved.duels['1|2'] = 1;
    backlog.recordDuel(1, 2, 1);
    http
      .expectOne('/api/duels?steamid=123')
      .flush({ error: 'Base de datos caída' }, { status: 500, statusText: 'Error' });
    await flush();
    expect(backlog.syncError()).toContain('Base de datos caída');
    expect(JSON.parse(localStorage.getItem('sb:123')!).duels).toEqual({ '1|2': 1 }); // no se pierde
  });

  it('pide etiquetas de los más jugados además de los candidatos', () => {
    cached({ status: { 2: 'pasado' } });
    const backlog = TestBed.inject(Backlog);
    http.expectOne('/api/state?steamid=123').flush({ status: { 2: 'pasado' }, duels: {} });
    expect(backlog.tagTargets().map((g) => g.appid)).toEqual([2, 1]);
  });

  it('ignora una caché corrupta', () => {
    localStorage.setItem('sb:last', '{no es json');
    const backlog = TestBed.inject(Backlog);
    expect(backlog.loadedAt()).toBeNull();
  });
});

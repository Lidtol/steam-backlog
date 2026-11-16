import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Backlog, ago } from './backlog';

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

  /** El servidor dice quién ha iniciado sesión (null: nadie). */
  async function session(steamid: string | null) {
    http.expectOne('/api/auth/me').flush({ steamid, name: steamid && 'Alguien' });
    await flush();
  }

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

  it('sin caché empieza vacío y solo pregunta por la sesión', async () => {
    const backlog = TestBed.inject(Backlog);
    expect(backlog.loadedAt()).toBeNull();
    expect(backlog.games()).toEqual([]);
    await session(null);
  });

  it('al recargar recupera la última biblioteca y sincroniza estados y duelos con el servidor', async () => {
    cached({ status: { 1: 'pasado' }, duels: { '1|2': 2 } });
    const backlog = TestBed.inject(Backlog);
    expect(backlog.steamid).toBe('123');
    expect(backlog.lastQuery).toBe('alguien');
    expect(backlog.loadedAt()).toBe(1000);
    expect(backlog.games().map((g) => g.appid)).toEqual([2, 1]);
    expect(backlog.statusOf(games[0])).toBe('pasado'); // al instante, antes de que responda el servidor

    await session('123');
    expect(backlog.editable()).toBe(true);
    const req = http.expectOne('/api/state');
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
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {} });
    await flush();

    backlog.setStatus(1, 'jugando');
    const put = http.expectOne('/api/status?appid=1');
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual({ status: 'jugando' });
    put.flush({ status: 'jugando' });

    backlog.saved.duels['1|2'] = 1;
    backlog.recordDuel(1, 2, 1);
    http
      .expectOne('/api/duels')
      .flush({ error: 'Base de datos caída' }, { status: 500, statusText: 'Error' });
    await flush();
    expect(backlog.syncError()).toContain('Base de datos caída');
    expect(JSON.parse(localStorage.getItem('sb:123')!).duels).toEqual({ '1|2': 1 }); // no se pierde
  });

  it('la biblioteca de otra persona es de solo lectura y no toca el servidor', async () => {
    cached({ status: { 1: 'pasado' } });
    const backlog = TestBed.inject(Backlog);
    await session('999'); // sesión de otra cuenta: no se sincroniza
    expect(backlog.editable()).toBe(false);
    backlog.setStatus(2, 'abandonado');
    backlog.clearStatus(1);
    expect(backlog.statusOf(games[0])).toBe('pasado'); // no ha cambiado nada
    expect(backlog.statusOf(games[1])).toBe('pendiente');
  });

  it('guarda la foto de hoy con los juegos por estado', async () => {
    cached({ status: { 2: 'pasado' } });
    const backlog = TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: { 2: 'pasado' }, duels: {} });
    await flush();
    const snapshot = backlog.saveSnapshot();
    const put = http.expectOne('/api/stats/today');
    expect(put.request.method).toBe('PUT');
    expect(put.request.body.counts).toMatchObject({ pasado: 1, pendiente: 1, sin_tocar: 0 });
    put.flush(null);
    await snapshot;
  });

  it('sugiere abandonar lo que llevas mucho sin abrir', async () => {
    const old = Math.floor(Date.now() / 1000) - 400 * 86400;
    const recent = Math.floor(Date.now() / 1000) - 3 * 86400;
    localStorage.setItem(
      'sb:last',
      JSON.stringify({
        q: 'yo',
        steamid: '123',
        games: [
          { appid: 1, name: 'Viejo', minutes: 50, lastPlayed: old },
          { appid: 2, name: 'Reciente', minutes: 50, lastPlayed: recent },
        ],
        at: 1000,
      }),
    );
    localStorage.setItem('sb:123', JSON.stringify({ status: { 1: 'jugando', 2: 'jugando' } }));
    const backlog = TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: { 1: 'jugando', 2: 'jugando' }, duels: {} });
    await flush();
    const [viejo, reciente] = backlog.games().sort((a, b) => a.appid - b.appid);
    expect(backlog.isStale(viejo)).toBe(true);
    expect(backlog.isStale(reciente)).toBe(false);
    backlog.dismissStale(viejo);
    expect(backlog.isStale(viejo)).toBe(false);
  });

  it('pide etiquetas de los más jugados además de los candidatos', async () => {
    cached({ status: { 2: 'pasado' } });
    const backlog = TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: { 2: 'pasado' }, duels: {} });
    expect(backlog.tagTargets().map((g) => g.appid)).toEqual([2, 1]);
  });

  it('ignora una caché corrupta', async () => {
    localStorage.setItem('sb:last', '{no es json');
    const backlog = TestBed.inject(Backlog);
    expect(backlog.loadedAt()).toBeNull();
    await session(null);
  });

  it('dice hace cuánto se jugó', () => {
    const now = Date.UTC(2026, 10, 16);
    const s = (days: number) => now / 1000 - days * 86400;
    expect(ago(0, now)).toBe('');
    expect(ago(s(0.5), now)).toBe('hoy');
    expect(ago(s(10), now)).toBe('hace 10 días');
    expect(ago(s(200), now)).toBe('hace 7 meses');
    expect(ago(s(800), now)).toBe('hace 2 años');
  });
});

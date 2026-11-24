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
    // Con tu biblioteca cargada se consulta el enriquecimiento: los tests que no van de eso lo dejan sin responder
    http.match((r) => r.url.startsWith('/api/library/'));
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

  /** Responde al progreso del enriquecimiento y, si se pide, al catálogo de la biblioteca. */
  async function enrichment(progress: object, catalog?: object) {
    http.expectOne('/api/library/enrichment').flush(progress);
    await flush();
    if (catalog) {
      http.expectOne('/api/library/catalog').flush(catalog);
      await flush();
    }
  }

  it('sigue el enriquecimiento del servidor y trae etiquetas y juegos sin final cuando llegan', async () => {
    cached({});
    const backlog = TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {} });
    await flush();

    await enrichment({ pending: 2, done: 0, failed: 0 }, {});
    expect(backlog.enrichment()).toEqual({ pending: 2, done: 0, failed: 0 });
    expect(backlog.saved.tags).toEqual({});

    const version = backlog.version();
    await Promise.all([
      backlog.watchEnrichment(), // lo que haría el temporizador al cabo de unos segundos
      enrichment(
        { pending: 0, done: 2, failed: 0 },
        {
          1: { tags: ['Roguelike', 'Indie'] },
          2: { tags: [], store: { known: true, endless: true, reason: 'MMO' } },
        },
      ),
    ]);
    expect(backlog.saved.tags).toEqual({ 1: ['Roguelike', 'Indie'] });
    expect(backlog.endless(2)?.reason).toBe('MMO');
    expect(backlog.version()).toBeGreaterThan(version); // el selector y la tabla se recalculan
    expect(JSON.parse(localStorage.getItem('sb:123')!).tags).toEqual({ 1: ['Roguelike', 'Indie'] });
  });

  it('si el progreso no cambia no vuelve a pedir el catálogo', async () => {
    cached({});
    const backlog = TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {} });
    await flush();
    await enrichment({ pending: 5, done: 1, failed: 0 }, {});

    await Promise.all([backlog.watchEnrichment(), enrichment({ pending: 5, done: 1, failed: 0 })]);
    http.expectNone('/api/library/catalog');
  });

  it('una sugerencia de juego sin final descartada no vuelve aunque el servidor la repita', async () => {
    cached({ ach: { 2: { total: 10, achieved: 10, minutes: 500 } } });
    const backlog = TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {} });
    await flush();
    const mmo = { 2: { tags: [], store: { known: true, endless: true, reason: 'MMO' } } };
    await enrichment({ pending: 0, done: 2, failed: 0 }, mmo);
    expect(backlog.endless(2)).not.toBeNull();
    expect(backlog.statusOf(games[1])).toBe('pendiente'); // todos los logros, pero sin final: no cuenta como pasado

    backlog.dismissSuggestion(2);
    await Promise.all([
      backlog.watchEnrichment(),
      enrichment({ pending: 0, done: 2, failed: 1 }, mmo),
    ]);
    expect(backlog.endless(2)).toBeNull();
    expect(backlog.statusOf(games[1])).toBe('pasado');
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

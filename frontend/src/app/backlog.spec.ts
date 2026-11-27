import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import statusCases from '../../../test-data/status-cases.json';
import {
  Backlog,
  STATUSES,
  SortInfo,
  Status,
  aboutTime,
  ago,
  remainingSeconds,
  sortGames,
} from './backlog';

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
    // Con una biblioteca cargada se consultan su estado y el enriquecimiento: los tests que no van de eso lo dejan
    // sin responder
    http.match((r) => r.url.startsWith('/api/library/') || r.url === '/api/games/status');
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
    expect(req.request.body).toEqual({
      status: { 1: 'pasado' },
      duels: { '1|2': 2 },
      dismissed: [],
    });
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

  it('pide al servidor la foto de hoy: los números los cuenta él', async () => {
    cached({ status: { 2: 'pasado' } });
    const backlog = TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: { 2: 'pasado' }, duels: {} });
    await flush();
    const snapshot = backlog.saveSnapshot();
    const put = http.expectOne('/api/stats/today');
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toBeNull();
    put.flush(null);
    await snapshot;
  });

  /** Responde al estado que deduce el servidor para la biblioteca 123. */
  async function states(games: object, pending = 0) {
    http
      .expectOne((r) => r.url === '/api/games/status' && r.params.get('steamid') === '123')
      .flush({ games, pending });
    await flush();
  }

  it('los mismos casos dan el mismo estado que en el servidor (test-data/status-cases.json)', async () => {
    // Un juego por caso: el servidor responde lo que decide StatusResolver sin estado manual ("auto", comprobado en
    // ScorerTests) y el navegador pone encima el estado manual. Tiene que salir el mismo "expected".
    const list = statusCases.cases.map((c, i) => ({
      appid: i + 1,
      name: c.name,
      minutes: c.minutes,
    }));
    localStorage.setItem(
      'sb:last',
      JSON.stringify({ q: 'yo', steamid: '123', games: list, at: 1 }),
    );
    const manual = Object.fromEntries(
      statusCases.cases.flatMap((c, i) => (c.manual ? [[i + 1, c.manual]] : [])),
    );
    localStorage.setItem('sb:123', JSON.stringify({ status: manual }));
    const backlog = TestBed.inject(Backlog);
    await states(
      Object.fromEntries(
        statusCases.cases.map((c, i) => [
          i + 1,
          { status: c.auto, ...(c.total === null ? {} : { unlocked: c.unlocked, total: c.total }) },
        ]),
      ),
    );
    for (const [i, c] of statusCases.cases.entries()) {
      expect(backlog.statusOf(list[i]), c.name).toBe(c.expected);
    }
    await session(null);
  });

  it('cuenta los pasados igual que el servidor: los suyos y, encima, los elegidos a mano', async () => {
    cached({ status: { 1: 'pasado' } });
    const backlog = TestBed.inject(Backlog);
    expect(backlog.counts().pasado).toBe(1); // sin respuesta del servidor, el 2 se deduce por horas
    await states({ 1: { status: 'pendiente' }, 2: { status: 'pasado', unlocked: 10, total: 10 } });
    const expected = Object.fromEntries(STATUSES.map(([k]) => [k, 0])) as Record<Status, number>;
    expected.pasado = 2;
    expect(backlog.counts()).toEqual(expected);
    expect(backlog.achievements(2)).toEqual({ unlocked: 10, total: 10 });
    expect(JSON.parse(localStorage.getItem('sb:123')!).states[2].status).toBe('pasado'); // para pintar al recargar
    await session(null);
  });

  it('sigue preguntando por los logros mientras el servidor los consulta, también en la biblioteca de otro', async () => {
    vi.useFakeTimers();
    try {
      const reply = async (games: object, pending: number) => {
        http.expectOne((r) => r.url === '/api/games/status').flush({ games, pending });
        await vi.advanceTimersByTimeAsync(0);
      };
      cached({ ach: { 2: { total: 10, achieved: 10, minutes: 500 } } }); // logros de antes: ya no se usan
      const backlog = TestBed.inject(Backlog);
      http.expectOne('/api/auth/me').flush({ steamid: '999', name: 'Otra' }); // no es tu biblioteca
      expect(backlog.statusOf(games[1])).toBe('pendiente');
      await reply({ 2: { status: 'pendiente' } }, 1);
      expect(JSON.parse(localStorage.getItem('sb:123')!).ach).toBeUndefined();

      await vi.advanceTimersByTimeAsync(5000);
      await reply({ 2: { status: 'pasado', unlocked: 10, total: 10 } }, 0);
      expect(backlog.statusOf(games[1])).toBe('pasado');
      await vi.advanceTimersByTimeAsync(5000);
      http.expectNone((r) => r.url === '/api/games/status'); // ya no quedan logros por consultar
    } finally {
      vi.useRealTimers();
    }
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

  it('calcula lo que falta al ritmo medido, y nada mientras no se ha completado ningún juego', () => {
    const start = { at: 0, done: 10 };
    expect(remainingSeconds(start, 60_000, 10, 100)).toBeNull(); // ninguno más desde que se empezó a medir
    expect(remainingSeconds(start, 60_000, 22, 120)).toBe(600); // 12 por minuto: 120 en 10 minutos
  });

  it('escribe el tiempo que falta en palabras', () => {
    expect(aboutTime(40)).toBe('menos de un minuto');
    expect(aboutTime(70)).toBe('un minuto');
    expect(aboutTime(660)).toBe('unos 11 min');
    expect(aboutTime(2 * 3600 + 100)).toBe('unas 2 h');
  });

  it('estima cuánto falta para completar los datos de la tienda según avanza', async () => {
    const now = vi.spyOn(Date, 'now');
    try {
      cached({});
      const backlog = TestBed.inject(Backlog);
      await session('123');
      http.expectOne('/api/state').flush({ status: {}, duels: {} });
      await flush();

      now.mockReturnValue(1_000_000);
      await enrichment({ pending: 120, done: 10, failed: 0 }, {}); // primera medida: aún no se sabe el ritmo
      expect(backlog.enrichmentEta()).toBeNull();

      now.mockReturnValue(1_060_000); // un minuto después, 12 más (uno ha fallado: también cuenta como acabado)
      await Promise.all([
        backlog.watchEnrichment(),
        enrichment({ pending: 108, done: 21, failed: 1 }, {}),
      ]);
      expect(backlog.enrichmentEta()).toBe(540); // 108 a 12 por minuto: 9 minutos

      now.mockReturnValue(1_120_000);
      await Promise.all([backlog.watchEnrichment(), enrichment({ pending: 0, done: 129, failed: 1 }, {})]);
      expect(backlog.enrichmentEta()).toBeNull(); // terminado
    } finally {
      now.mockRestore();
    }
  });

  it('una sugerencia de juego sin final descartada se guarda en el servidor y no vuelve', async () => {
    cached({});
    const backlog = TestBed.inject(Backlog);
    await states({ 2: { status: 'pendiente', unlocked: 10, total: 10 } }); // todos los logros, pero sin final
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {}, dismissed: [] });
    await flush();
    const mmo = { 2: { tags: [], store: { known: true, endless: true, reason: 'MMO' } } };
    await enrichment({ pending: 0, done: 2, failed: 0 }, mmo);
    expect(backlog.endless(2)).not.toBeNull();
    expect(backlog.statusOf(games[1])).toBe('pendiente');

    backlog.dismissSuggestion(2);
    const put = http.expectOne('/api/dismissed?appid=2');
    expect(put.request.method).toBe('PUT');
    put.flush(null);
    await flush();
    await states({ 2: { status: 'pasado', unlocked: 10, total: 10 } }); // el servidor vuelve a decidir
    expect(backlog.statusOf(games[1])).toBe('pasado');

    await Promise.all([
      backlog.watchEnrichment(),
      enrichment({ pending: 0, done: 2, failed: 1 }, mmo),
    ]);
    expect(backlog.endless(2)).toBeNull(); // aunque el catálogo lo repita
    http.match((r) => r.url === '/api/games/status'); // al cambiar el catálogo vuelve a preguntar: no hace falta responder
  });

  it('sube las sugerencias descartadas que solo estaban en el navegador', async () => {
    cached({ dismissed: { 2: true } });
    const backlog = TestBed.inject(Backlog);
    await session('123');
    const req = http.expectOne('/api/state');
    expect(req.request.body.dismissed).toEqual([2]);
    req.flush({ status: {}, duels: {}, dismissed: [2, 7] });
    await flush();
    expect(backlog.saved.dismissed).toEqual({ 2: true, 7: true });
  });

  it('ignora una caché corrupta', async () => {
    localStorage.setItem('sb:last', '{no es json');
    const backlog = TestBed.inject(Backlog);
    expect(backlog.loadedAt()).toBeNull();
    await session(null);
  });

  it('sigue funcionando si localStorage está lleno o bloqueado', async () => {
    const backlog = TestBed.inject(Backlog);
    await session(null);
    const full = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('Sin espacio', 'QuotaExceededError');
    });
    const before = backlog.version();
    try {
      expect(() => backlog.persist()).not.toThrow();
      expect(backlog.version()).toBe(before + 1); // la tabla se vuelve a pintar igualmente
    } finally {
      full.mockRestore();
    }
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

describe('sortGames', () => {
  // Hollow: muchas horas, todo conseguido y pasado · Celeste: pocas horas, la mitad, jugando, el más corto
  // Abzû: sin jugar, sin logros ni duración · Dota: sin final y sin logros consultados
  const games = [
    { appid: 1, name: 'Hollow Knight', minutes: 5000, lastPlayed: 300 },
    { appid: 2, name: 'Celeste', minutes: 600, lastPlayed: 900 },
    { appid: 3, name: 'Abzû', minutes: 0, lastPlayed: 0 },
    { appid: 4, name: 'Dota 2', minutes: 9000, lastPlayed: 100 },
  ];
  const info: Record<number, SortInfo> = {
    1: { status: 'pasado', ach: { unlocked: 63, total: 63 }, duration: 27 },
    2: { status: 'jugando', ach: { unlocked: 20, total: 40 }, duration: 8 },
    3: { status: 'sin_tocar', ach: { unlocked: 0, total: 0 }, duration: null },
    4: { status: 'sin_final', ach: null, duration: 120 },
  };
  const order = (sort: Parameters<typeof sortGames>[1]) =>
    sortGames(games, sort, (g) => info[g.appid]).map((g) => g.name);

  it('por horas, en los dos sentidos', () => {
    expect(order('horas')).toEqual(['Dota 2', 'Hollow Knight', 'Celeste', 'Abzû']);
    expect(order('horas_asc')).toEqual(['Abzû', 'Celeste', 'Hollow Knight', 'Dota 2']);
  });

  it('por nombre, con las reglas del español', () => {
    expect(order('nombre')).toEqual(['Abzû', 'Celeste', 'Dota 2', 'Hollow Knight']);
  });

  it('por última partida, con los que nunca has jugado al final', () => {
    expect(order('reciente')).toEqual(['Celeste', 'Hollow Knight', 'Dota 2', 'Abzû']);
  });

  it('por porcentaje de logros, con los que no tienen o no se saben al final', () => {
    expect(order('logros')).toEqual(['Hollow Knight', 'Celeste', 'Abzû', 'Dota 2']);
  });

  it('por duración, con los que no tienen estimación al final en los dos sentidos', () => {
    expect(order('corto')).toEqual(['Celeste', 'Hollow Knight', 'Dota 2', 'Abzû']);
    expect(order('largo')).toEqual(['Dota 2', 'Hollow Knight', 'Celeste', 'Abzû']);
  });

  it('por estado: primero los pasados y, dentro de cada estado, los más jugados', () => {
    const tied: Record<number, SortInfo> = { ...info, 2: { ...info[2], status: 'pasado' } };
    expect(sortGames(games, 'estado', (g) => tied[g.appid]).map((g) => g.name)).toEqual([
      'Hollow Knight', // pasado, 5000 min
      'Celeste', // pasado, 600 min
      'Abzû', // sin tocar
      'Dota 2', // sin final
    ]);
  });

  it('no cambia la lista original', () => {
    order('nombre');
    expect(games[0].name).toBe('Hollow Knight');
  });
});

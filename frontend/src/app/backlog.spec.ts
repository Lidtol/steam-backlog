import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import statusCases from '../../../test-data/status-cases.json';
import { Backlog } from './backlog';
import { EnrichmentWatcher } from './enrichment';
import { STATUSES, Status } from './games';
import { LibraryStore } from './library-store';
import { Snapshots } from './snapshots';
import { SyncService } from './sync';

const flush = () => new Promise((r) => setTimeout(r));

// Caracterización: la biblioteca entera (carga, store, sincronización, enriquecimiento y fotos) probada desde fuera,
// por las peticiones al servidor, lo que queda en localStorage y lo que ven las pantallas. Se escribió antes de
// dividir backlog.ts y tiene que seguir pasando igual.
describe('Backlog', () => {
  let http: HttpTestingController;
  let store: LibraryStore;
  let sync: SyncService;
  let watcher: EnrichmentWatcher;
  let snapshots: Snapshots;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    store = TestBed.inject(LibraryStore);
    sync = TestBed.inject(SyncService);
    watcher = TestBed.inject(EnrichmentWatcher);
    snapshots = TestBed.inject(Snapshots);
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

  /**
   * Lo guardado en el navegador para un perfil. SyncService lo escribe con un effect, que Angular ejecuta en su
   * siguiente pasada: TestBed.tick() la hace ya, como pasaría en la app un instante después.
   */
  function stored(steamid = '123') {
    TestBed.tick();
    return JSON.parse(localStorage.getItem(`sb:${steamid}`) || '{}');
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
    TestBed.inject(Backlog);
    expect(store.loadedAt()).toBeNull();
    expect(store.games()).toEqual([]);
    await session(null);
  });

  it('al recargar recupera la última biblioteca y sincroniza estados y duelos con el servidor', async () => {
    cached({ status: { 1: 'pasado' }, duels: { '1|2': 2 } });
    TestBed.inject(Backlog);
    expect(store.steamid()).toBe('123');
    expect(store.lastQuery()).toBe('alguien');
    expect(store.loadedAt()).toBe(1000);
    expect(store.games().map((g) => g.appid)).toEqual([2, 1]);
    expect(store.statusOf(games[0])).toBe('pasado'); // al instante, antes de que responda el servidor

    await session('123');
    expect(store.editable()).toBe(true);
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

    expect(store.statusOf(games[0])).toBe('abandonado');
    expect(store.statusOf(games[1])).toBe('jugando');
    expect(stored().status).toEqual({
      1: 'abandonado',
      2: 'jugando',
    });
  });

  it('guarda estados y duelos en el servidor y avisa si falla', async () => {
    cached({});
    TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {} });
    await flush();

    sync.setStatus(1, 'jugando');
    const put = http.expectOne('/api/status?appid=1');
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toEqual({ status: 'jugando' });
    put.flush({ status: 'jugando' });

    sync.recordDuel(1, 2, 1);
    http
      .expectOne('/api/duels')
      .flush({ error: 'Base de datos caída' }, { status: 500, statusText: 'Error' });
    await flush();
    expect(sync.syncError()).toContain('Base de datos caída');
    expect(stored().duels).toEqual({ '1|2': 1 }); // no se pierde
  });

  it('la biblioteca de otra persona es de solo lectura y no toca el servidor', async () => {
    cached({ status: { 1: 'pasado' } });
    TestBed.inject(Backlog);
    await session('999'); // sesión de otra cuenta: no se sincroniza
    expect(store.editable()).toBe(false);
    sync.setStatus(2, 'abandonado');
    sync.clearStatus(1);
    expect(store.statusOf(games[0])).toBe('pasado'); // no ha cambiado nada
    expect(store.statusOf(games[1])).toBe('pendiente');
  });

  it('pide al servidor la foto de hoy: los números los cuenta él', async () => {
    cached({ status: { 2: 'pasado' } });
    TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: { 2: 'pasado' }, duels: {} });
    await flush();
    const snapshot = snapshots.save();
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
    TestBed.inject(Backlog);
    await states(
      Object.fromEntries(
        statusCases.cases.map((c, i) => [
          i + 1,
          { status: c.auto, ...(c.total === null ? {} : { unlocked: c.unlocked, total: c.total }) },
        ]),
      ),
    );
    for (const [i, c] of statusCases.cases.entries()) {
      expect(store.statusOf(list[i]), c.name).toBe(c.expected);
    }
    await session(null);
  });

  it('cuenta los pasados igual que el servidor: los suyos y, encima, los elegidos a mano', async () => {
    cached({ status: { 1: 'pasado' } });
    TestBed.inject(Backlog);
    expect(store.counts().pasado).toBe(1); // sin respuesta del servidor, el 2 se deduce por horas
    await states({ 1: { status: 'pendiente' }, 2: { status: 'pasado', unlocked: 10, total: 10 } });
    const expected = Object.fromEntries(STATUSES.map(([k]) => [k, 0])) as Record<Status, number>;
    expected.pasado = 2;
    expect(store.counts()).toEqual(expected);
    expect(store.achievements(2)).toEqual({ unlocked: 10, total: 10 });
    expect(stored().states[2].status).toBe('pasado'); // para pintar al recargar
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
      TestBed.inject(Backlog);
      http.expectOne('/api/auth/me').flush({ steamid: '999', name: 'Otra' }); // no es tu biblioteca
      expect(store.statusOf(games[1])).toBe('pendiente');
      await reply({ 2: { status: 'pendiente' } }, 1);
      expect(stored().ach).toBeUndefined();

      await vi.advanceTimersByTimeAsync(5000);
      await reply({ 2: { status: 'pasado', unlocked: 10, total: 10 } }, 0);
      expect(store.statusOf(games[1])).toBe('pasado');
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
    TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: { 1: 'jugando', 2: 'jugando' }, duels: {} });
    await flush();
    const [viejo, reciente] = store.games().sort((a, b) => a.appid - b.appid);
    expect(store.isStale(viejo)).toBe(true);
    expect(store.isStale(reciente)).toBe(false);
    store.dismissStale(viejo);
    expect(store.isStale(viejo)).toBe(false);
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
    TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {} });
    await flush();

    await enrichment({ pending: 2, done: 0, failed: 0 }, {});
    expect(watcher.enrichment()).toEqual({ pending: 2, done: 0, failed: 0 });
    expect(store.tags()).toEqual({});

    await Promise.all([
      watcher.watch(), // lo que haría el temporizador al cabo de unos segundos
      enrichment(
        { pending: 0, done: 2, failed: 0 },
        {
          1: { tags: ['Roguelike', 'Indie'] },
          2: { tags: [], store: { known: true, endless: true, reason: 'MMO' } },
        },
      ),
    ]);
    expect(store.tags()).toEqual({ 1: ['Roguelike', 'Indie'] });
    expect(store.endless(2)?.reason).toBe('MMO');
    expect(stored().tags).toEqual({ 1: ['Roguelike', 'Indie'] });
  });

  it('si el progreso no cambia no vuelve a pedir el catálogo', async () => {
    cached({});
    TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {} });
    await flush();
    await enrichment({ pending: 5, done: 1, failed: 0 }, {});

    await Promise.all([watcher.watch(), enrichment({ pending: 5, done: 1, failed: 0 })]);
    http.expectNone('/api/library/catalog');
  });



  it('estima cuánto falta para completar los datos de la tienda según avanza', async () => {
    const now = vi.spyOn(Date, 'now');
    try {
      cached({});
      TestBed.inject(Backlog);
      await session('123');
      http.expectOne('/api/state').flush({ status: {}, duels: {} });
      await flush();

      now.mockReturnValue(1_000_000);
      await enrichment({ pending: 120, done: 10, failed: 0 }, {}); // primera medida: aún no se sabe el ritmo
      expect(watcher.eta()).toBeNull();

      now.mockReturnValue(1_060_000); // un minuto después, 12 más (uno ha fallado: también cuenta como acabado)
      await Promise.all([
        watcher.watch(),
        enrichment({ pending: 108, done: 21, failed: 1 }, {}),
      ]);
      expect(watcher.eta()).toBe(540); // 108 a 12 por minuto: 9 minutos

      now.mockReturnValue(1_120_000);
      await Promise.all([watcher.watch(), enrichment({ pending: 0, done: 129, failed: 1 }, {})]);
      expect(watcher.eta()).toBeNull(); // terminado
    } finally {
      now.mockRestore();
    }
  });

  it('una sugerencia de juego sin final descartada se guarda en el servidor y no vuelve', async () => {
    cached({});
    TestBed.inject(Backlog);
    await states({ 2: { status: 'pendiente', unlocked: 10, total: 10 } }); // todos los logros, pero sin final
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {}, dismissed: [] });
    await flush();
    const mmo = { 2: { tags: [], store: { known: true, endless: true, reason: 'MMO' } } };
    await enrichment({ pending: 0, done: 2, failed: 0 }, mmo);
    expect(store.endless(2)).not.toBeNull();
    expect(store.statusOf(games[1])).toBe('pendiente');

    sync.dismissSuggestion(2);
    const put = http.expectOne('/api/dismissed?appid=2');
    expect(put.request.method).toBe('PUT');
    put.flush(null);
    await flush();
    await states({ 2: { status: 'pasado', unlocked: 10, total: 10 } }); // el servidor vuelve a decidir
    expect(store.statusOf(games[1])).toBe('pasado');

    await Promise.all([
      watcher.watch(),
      enrichment({ pending: 0, done: 2, failed: 1 }, mmo),
    ]);
    expect(store.endless(2)).toBeNull(); // aunque el catálogo lo repita
    http.match((r) => r.url === '/api/games/status'); // al cambiar el catálogo vuelve a preguntar: no hace falta responder
  });

  it('sube las sugerencias descartadas que solo estaban en el navegador', async () => {
    cached({ dismissed: { 2: true } });
    TestBed.inject(Backlog);
    await session('123');
    const req = http.expectOne('/api/state');
    expect(req.request.body.dismissed).toEqual([2]);
    req.flush({ status: {}, duels: {}, dismissed: [2, 7] });
    await flush();
    expect(store.dismissed()).toEqual({ 2: true, 7: true });
  });

  it('ignora una caché corrupta', async () => {
    localStorage.setItem('sb:last', '{no es json');
    TestBed.inject(Backlog);
    expect(store.loadedAt()).toBeNull();
    await session(null);
  });

  it('sigue funcionando si localStorage está lleno o bloqueado', async () => {
    cached({});
    TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {} });
    await flush();
    const full = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('Sin espacio', 'QuotaExceededError');
    });
    try {
      sync.setStatus(1, 'pasado');
      http.expectOne('/api/status?appid=1').flush(null);
      TestBed.tick(); // aquí intenta guardarlo en el navegador, y no puede
      expect(full).toHaveBeenCalled();
      expect(store.statusOf(games[0])).toBe('pasado'); // la tabla lo pinta igualmente
    } finally {
      full.mockRestore();
    }
  });

  // Caracterización (P2-2): lo que ya hacía backlog.ts y no tenía test, para que al dividirlo no cambie nada.

  it('carga un perfil: lo resuelve, descarga sus juegos de más a menos jugado y lo guarda para la próxima visita', async () => {
    const now = vi.spyOn(Date, 'now').mockReturnValue(5000);
    try {
      const backlog = TestBed.inject(Backlog);
      await session(null);
      const loading = backlog.load('alguien');
      expect(store.loading()).toBe(true);
      http
        .expectOne((r) => r.url === '/api/resolve' && r.params.get('q') === 'alguien')
        .flush({ steamid: '456' });
      await flush();
      http
        .expectOne((r) => r.url === '/api/games' && r.params.get('steamid') === '456')
        .flush(games);
      await loading;
      expect(store.loading()).toBe(false);
      expect(store.steamid()).toBe('456');
      expect(store.lastQuery()).toBe('alguien');
      expect(store.loadedAt()).toBe(5000);
      expect(store.games().map((g) => g.appid)).toEqual([2, 1]);
      expect(JSON.parse(localStorage.getItem('sb:last')!)).toEqual({
        q: 'alguien',
        steamid: '456',
        games,
        at: 5000,
      });
    } finally {
      now.mockRestore();
    }
  });

  it('si la carga falla deja de decir «cargando» y deja pasar el error', async () => {
    const backlog = TestBed.inject(Backlog);
    await session(null);
    const loading = backlog.load('nadie');
    http
      .expectOne((r) => r.url === '/api/resolve')
      .flush({ error: 'No encuentro ese perfil' }, { status: 404, statusText: 'Not Found' });
    await expect(loading).rejects.toThrow('No encuentro ese perfil');
    expect(store.loading()).toBe(false);
    expect(store.loadedAt()).toBeNull();
  });

  it('quitar el estado elegido a mano vuelve al que deduce el servidor y se guarda en los dos sitios', async () => {
    cached({ status: { 2: 'pasado' } });
    TestBed.inject(Backlog);
    await states({ 2: { status: 'jugando' } });
    await session('123');
    http.expectOne('/api/state').flush({ status: { 2: 'pasado' }, duels: {} });
    await flush();
    expect(store.statusOf(games[1])).toBe('pasado');

    sync.clearStatus(2);
    expect(store.statusOf(games[1])).toBe('jugando');
    const put = http.expectOne('/api/status?appid=2');
    expect(put.request.body).toEqual({ status: '' });
    put.flush(null);
    expect(stored().status).toEqual({});
  });

  it('repasa los juegos con horas sin estado elegido y propone los sin tocar, pendientes y en curso', async () => {
    const list = [
      { appid: 1, name: 'Sin tocar', minutes: 0 },
      { appid: 2, name: 'Pasado', minutes: 50 },
      { appid: 3, name: 'Pendiente', minutes: 30 },
      { appid: 4, name: 'Jugando', minutes: 10 },
    ];
    localStorage.setItem('sb:last', JSON.stringify({ q: 'yo', steamid: '123', games: list, at: 1 }));
    localStorage.setItem('sb:123', JSON.stringify({ status: { 2: 'pasado', 4: 'jugando' } }));
    TestBed.inject(Backlog);
    expect(store.toReview().map((g) => g.appid)).toEqual([3]);
    expect(store.candidates().map((g) => g.appid)).toEqual([3, 4, 1]);
    await session(null);
  });

  it('una sugerencia de abandono descartada vuelve si lo juegas otra vez', async () => {
    const old = Math.floor(Date.now() / 1000) - 400 * 86400;
    const viejo = { appid: 1, name: 'Viejo', minutes: 50, lastPlayed: old };
    localStorage.setItem(
      'sb:last',
      JSON.stringify({ q: 'yo', steamid: '123', games: [viejo], at: 1 }),
    );
    localStorage.setItem('sb:123', JSON.stringify({ status: { 1: 'jugando' } }));
    TestBed.inject(Backlog);
    store.dismissStale(viejo);
    expect(store.isStale(viejo)).toBe(false);
    // lo abres un día y lo vuelves a dejar: sigue haciendo mucho, así que se vuelve a sugerir
    expect(store.isStale({ ...viejo, lastPlayed: old + 86400 })).toBe(true);
    expect(stored().stale).toEqual({ 1: old });
    await session(null);
  });

  it('si cambias de perfil mientras responde el servidor, lo del anterior no pisa al nuevo', async () => {
    cached({});
    const backlog = TestBed.inject(Backlog);
    await session('123');
    const oldState = http.expectOne('/api/state'); // aún sin responder
    void backlog.loadDurations();
    const oldDurations = http.expectOne(
      (r) => r.url === '/api/durations' && r.params.get('steamid') === '123',
    );
    const oldStates = http.expectOne(
      (r) => r.url === '/api/games/status' && r.params.get('steamid') === '123',
    );

    const loading = backlog.load('otro');
    http.expectOne('/api/resolve?q=otro').flush({ steamid: '456' });
    await flush();
    http.expectOne('/api/games?steamid=456').flush([{ appid: 1, name: 'Otro', minutes: 5 }]);
    await loading;

    oldState.flush({ status: { 1: 'pasado' }, duels: {} });
    oldDurations.flush({ 1: { hours: 9, samples: 3, source: 'pasados' } });
    oldStates.flush({ games: { 1: { status: 'pasado' } }, pending: 0 });
    await flush();
    expect(store.steamid()).toBe('456');
    expect(store.statusOf({ appid: 1, name: 'Otro', minutes: 5 })).toBe('pendiente');
    expect(store.durations()).toEqual({});
    expect(stored('456').status ?? {}).toEqual({});
  });

  it('deja de preguntar por el enriquecimiento si la sesión caduca, y lo reintenta con otros fallos', async () => {
    vi.useFakeTimers();
    try {
      cached({});
      TestBed.inject(Backlog);
      http.expectOne('/api/auth/me').flush({ steamid: '123', name: 'Yo' });
      await vi.advanceTimersByTimeAsync(0);
      http.expectOne('/api/state').flush({ status: {}, duels: {} });
      await vi.advanceTimersByTimeAsync(0);

      http
        .expectOne('/api/library/enrichment')
        .flush({ error: 'Algo ha fallado' }, { status: 500, statusText: 'Error' });
      await vi.advanceTimersByTimeAsync(5000);
      http
        .expectOne('/api/library/enrichment')
        .flush({ error: 'Inicia sesión' }, { status: 401, statusText: 'Unauthorized' });
      await vi.advanceTimersByTimeAsync(20_000);
      http.expectNone('/api/library/enrichment');
      http.match('/api/stats/today'); // la foto que se pide al sincronizar: aquí no importa
    } finally {
      vi.useRealTimers();
    }
  });

  it('junta los cambios seguidos en una sola foto del día', async () => {
    vi.useFakeTimers();
    try {
      cached({});
      TestBed.inject(Backlog);
      http.expectOne('/api/auth/me').flush({ steamid: '123', name: 'Yo' });
      await vi.advanceTimersByTimeAsync(0);
      http.expectOne('/api/state').flush({ status: {}, duels: {} });
      await vi.advanceTimersByTimeAsync(1000);

      sync.setStatus(1, 'jugando');
      http.expectOne('/api/status?appid=1').flush(null);
      await vi.advanceTimersByTimeAsync(1000);
      sync.setStatus(2, 'pasado');
      http.expectOne('/api/status?appid=2').flush(null);
      await vi.advanceTimersByTimeAsync(1999);
      http.expectNone('/api/stats/today'); // cada cambio vuelve a esperar 2 s
      await vi.advanceTimersByTimeAsync(1);
      http.expectOne('/api/stats/today').flush(null);
    } finally {
      vi.useRealTimers();
    }
  });

  it('no pide la foto del día de la biblioteca de otra persona', async () => {
    cached({});
    TestBed.inject(Backlog);
    await session('999');
    await snapshots.save();
    http.expectNone('/api/stats/today');
  });

  it('no pide la foto del día de una biblioteca sin juegos', async () => {
    localStorage.setItem('sb:last', JSON.stringify({ q: 'yo', steamid: '123', games: [], at: 1 }));
    TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: {}, duels: {} });
    await flush();
    await snapshots.save();
    http.expectNone('/api/stats/today');
  });

  it('si no puede sincronizar lo dice, y al reintentar con éxito deja de decirlo', async () => {
    cached({ status: { 1: 'pasado' } });
    TestBed.inject(Backlog);
    await session('123');
    http
      .expectOne('/api/state')
      .flush({ error: 'Base de datos caída' }, { status: 500, statusText: 'Error' });
    await flush();
    expect(sync.syncError()).toBe(
      'No se ha podido sincronizar con el servidor: Base de datos caída',
    );
    expect(store.statusOf(games[0])).toBe('pasado'); // se queda con lo del navegador

    const retry = sync.sync();
    http.expectOne('/api/state').flush({ status: { 1: 'pasado' }, duels: {} });
    await retry;
    expect(sync.syncError()).toBe('');
  });

  it('guarda en el navegador con las mismas claves de siempre, para no perder la caché de nadie', async () => {
    cached({ status: { 1: 'pasado' } });
    TestBed.inject(Backlog);
    await session('123');
    http.expectOne('/api/state').flush({ status: { 1: 'pasado' }, duels: { '1|2': 2 } });
    await flush();
    const saved = stored();
    expect(Object.keys(saved).sort()).toEqual([
      'dismissed',
      'duels',
      'queue',
      'queueTag',
      'stale',
      'states',
      'status',
      'store',
      'tags',
    ]);
    expect(saved.status).toEqual({ 1: 'pasado' });
    expect(saved.duels).toEqual({ '1|2': 2 });
  });

});

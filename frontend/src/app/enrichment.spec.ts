import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Auth } from './auth';
import { EnrichmentWatcher, remainingSeconds } from './enrichment';
import { LibraryStore, emptySaved } from './library-store';
import { Snapshots } from './snapshots';

describe('remainingSeconds', () => {
  it('calcula lo que falta al ritmo medido, y nada mientras no se ha completado ningún juego', () => {
    const start = { at: 0, done: 10 };
    expect(remainingSeconds(start, 60_000, 10, 100)).toBeNull(); // ninguno más desde que se empezó a medir
    expect(remainingSeconds(start, 60_000, 22, 120)).toBe(600); // 12 por minuto: 120 en 10 minutos
  });
});

describe('EnrichmentWatcher', () => {
  let http: HttpTestingController;
  let store: LibraryStore;
  let watcher: EnrichmentWatcher;
  const flush = () => new Promise((r) => setTimeout(r));
  const states = (games: object, pending = 0) =>
    http.expectOne('/api/games/status?steamid=123').flush({ games, pending });

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    store = TestBed.inject(LibraryStore);
    watcher = TestBed.inject(EnrichmentWatcher);
    TestBed.inject(Auth).me.set({ steamid: '123', name: 'Yo' });
    http.match('/api/auth/me');
    store.open(
      { q: 'yo', steamid: '123', games: [{ appid: 1, name: 'Uno', minutes: 5 }], at: 1 },
      emptySaved(),
    );
  });

  afterEach(() => http.verify());

  it('pone en el store las etiquetas y los juegos sin final del catálogo', async () => {
    const watching = watcher.watch();
    http.expectOne('/api/library/enrichment').flush({ pending: 0, done: 1, failed: 0 });
    await flush();
    http.expectOne('/api/library/catalog').flush({
      1: { tags: ['Indie'], store: { known: true, endless: true, reason: 'MMO' } },
    });
    await watching;
    expect(store.tags()).toEqual({ 1: ['Indie'] });
    expect(store.endless(1)?.reason).toBe('MMO');
  });

  it('si los estados no cambian deja el mismo objeto y no pide otra foto', async () => {
    const schedule = vi.spyOn(TestBed.inject(Snapshots), 'schedule').mockImplementation(() => {});
    const loading = watcher.loadStates();
    states({ 1: { status: 'pasado' } });
    await loading;
    expect(schedule).toHaveBeenCalledTimes(1);
    const first = store.states();

    const again = watcher.loadStates();
    states({ 1: { status: 'pasado' } });
    await again;
    expect(store.states()).toBe(first); // ni la tabla se recalcula ni se vuelve a guardar
    expect(schedule).toHaveBeenCalledTimes(1);
  });

  it('al cambiar de biblioteca olvida el progreso y deja de preguntar', async () => {
    vi.useFakeTimers();
    try {
      const watching = watcher.watch();
      http.expectOne('/api/library/enrichment').flush({ pending: 3, done: 1, failed: 0 });
      await vi.advanceTimersByTimeAsync(0);
      http.expectOne('/api/library/catalog').flush({});
      await watching;
      expect(watcher.enrichment()).not.toBeNull();

      watcher.reset();
      expect(watcher.enrichment()).toBeNull();
      expect(watcher.eta()).toBeNull();
      await vi.advanceTimersByTimeAsync(10_000);
      http.expectNone('/api/library/enrichment');
    } finally {
      vi.useRealTimers();
    }
  });
});

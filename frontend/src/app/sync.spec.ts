import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Auth } from './auth';
import { LibraryStore, emptySaved } from './library-store';
import { SyncService } from './sync';

describe('SyncService', () => {
  let http: HttpTestingController;
  let store: LibraryStore;
  let sync: SyncService;
  const library = (steamid: string) => ({
    q: steamid,
    steamid,
    games: [{ appid: 1, name: 'Uno', minutes: 5 }],
    at: 1,
  });
  /** Ejecuta los effects pendientes (en la app, Angular lo hace un instante después) y lee lo guardado. */
  const stored = (steamid: string) => {
    TestBed.tick();
    return JSON.parse(localStorage.getItem(`sb:${steamid}`) || 'null');
  };

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    store = TestBed.inject(LibraryStore);
    sync = TestBed.inject(SyncService);
    TestBed.inject(Auth).me.set({ steamid: '123', name: 'Yo' });
    http.match('/api/auth/me');
  });

  afterEach(() => {
    http.match('/api/games/status'); // al cambiar de estado puede volver a preguntar: aquí no importa
    http.verify();
    localStorage.clear();
  });

  it('cada cambio del store acaba en localStorage, sin llamar a nada', () => {
    store.open(library('123'), emptySaved());
    store.queue.set([1]);
    expect(stored('123').queue).toEqual([1]);
    store.tags.set({ 1: ['Indie'] });
    expect(stored('123').tags).toEqual({ 1: ['Indie'] });
  });

  it('sin biblioteca no guarda nada', () => {
    store.queue.set([1]);
    TestBed.tick();
    expect(localStorage.length).toBe(0);
  });

  it('nunca guarda lo de una biblioteca con la clave de otra', () => {
    store.open(library('123'), { ...emptySaved(), status: { 1: 'pasado' } });
    TestBed.tick();
    store.open(library('456'), emptySaved());
    expect(stored('456').status).toEqual({});
    expect(stored('123').status).toEqual({ 1: 'pasado' });
  });

  it('lee la caché de un perfil rellenando lo que falte y sin los logros de antes', () => {
    localStorage.setItem('sb:123', JSON.stringify({ status: { 1: 'pasado' }, ach: { 1: {} } }));
    const saved = sync.cached('123');
    expect(saved).toEqual({ ...emptySaved(), status: { 1: 'pasado' } });
  });

  it('cambiar o quitar un estado lo guarda en el servidor sin tocar el objeto de antes', () => {
    store.open(library('123'), emptySaved());
    const before = store.status();
    sync.setStatus(1, 'jugando');
    expect(before).toEqual({});
    http.expectOne('/api/status?appid=1').flush(null);
    sync.clearStatus(1);
    expect(store.status()).toEqual({});
    expect(http.expectOne('/api/status?appid=1').request.body).toEqual({ status: '' });
  });

  it('en la biblioteca de otra persona no cambia estados ni habla con el servidor', () => {
    store.open(library('456'), emptySaved());
    sync.setStatus(1, 'pasado');
    sync.clearStatus(1);
    void sync.sync();
    expect(store.status()).toEqual({});
    http.expectNone(() => true);
  });

  it('un duelo se anota con el appid menor delante, como lo busca rank', () => {
    store.open(library('123'), emptySaved());
    sync.recordDuel(9, 4, 9);
    expect(store.duels()).toEqual({ '4|9': 9 });
    expect(http.expectOne('/api/duels').request.body).toEqual({ a: 9, b: 4, winner: 9 });
  });

  it('si falla una escritura lo dice, y la siguiente que va bien lo borra', async () => {
    store.open(library('123'), emptySaved());
    sync.setStatus(1, 'pasado');
    http
      .expectOne('/api/status?appid=1')
      .flush({ error: 'Base de datos caída' }, { status: 500, statusText: 'Error' });
    await new Promise((r) => setTimeout(r));
    expect(sync.syncError()).toBe('No se ha podido guardar en el servidor: Base de datos caída');
    sync.setStatus(1, 'jugando');
    http.expectOne('/api/status?appid=1').flush(null);
    await new Promise((r) => setTimeout(r));
    expect(sync.syncError()).toBe('');
  });
});

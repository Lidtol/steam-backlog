import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Auth } from './auth';
import { LibraryStore, emptySaved } from './library-store';

// El store no habla con nadie: se le pone una biblioteca a mano y se le pregunta.
describe('LibraryStore', () => {
  let store: LibraryStore;
  const games = [
    { appid: 1, name: 'Poco', minutes: 5 },
    { appid: 2, name: 'Mucho', minutes: 500 },
    { appid: 3, name: 'Nuevo', minutes: 0 },
  ];
  const library = { q: 'yo', steamid: '123', games, at: 1 };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    store = TestBed.inject(LibraryStore);
    TestBed.inject(Auth).me.set({ steamid: '123', name: 'Yo' });
  });

  afterEach(() => TestBed.inject(HttpTestingController).match('/api/auth/me'));

  it('al abrir una biblioteca lo cambia todo a la vez y ordena de más a menos jugado', () => {
    store.durations.set({ 1: { hours: 3, samples: 2, source: 'pasados' } });
    store.open(library, { ...emptySaved(), status: { 1: 'pasado' }, queueTag: 'Indie' });
    expect(store.steamid()).toBe('123');
    expect(store.games().map((g) => g.appid)).toEqual([2, 1, 3]);
    expect(store.status()).toEqual({ 1: 'pasado' });
    expect(store.queueTag()).toBe('Indie');
    expect(store.durations()).toEqual({}); // las duraciones eran de la biblioteca anterior
  });

  it('el estado elegido a mano gana al del servidor, y sin ninguno se deduce por horas', () => {
    store.open(library, {
      ...emptySaved(),
      status: { 1: 'abandonado' },
      states: { 1: { status: 'pasado' }, 2: { status: 'jugando' } },
    });
    expect(store.statusOf(games[0])).toBe('abandonado');
    expect(store.statusOf(games[1])).toBe('jugando');
    expect(store.statusOf(games[2])).toBe('sin_tocar');
  });

  it('solo es editable la biblioteca de quien tiene la sesión', () => {
    expect(store.editable()).toBe(false); // aún no hay biblioteca
    store.open(library, emptySaved());
    expect(store.editable()).toBe(true);
    TestBed.inject(Auth).me.set({ steamid: '999', name: 'Otra' });
    expect(store.editable()).toBe(false);
  });

  it('los computed se enteran de cada cambio porque cada cambio es un objeto nuevo', () => {
    store.open(library, emptySaved());
    expect(store.counts().pasado).toBe(0);
    expect(store.toReview().map((g) => g.appid)).toEqual([2, 1]);
    store.status.update((s) => ({ ...s, 2: 'pasado' }));
    expect(store.counts().pasado).toBe(1);
    expect(store.toReview().map((g) => g.appid)).toEqual([1]);
    expect(store.candidates().map((g) => g.appid)).toEqual([1, 3]);
  });

  it('descartar una sugerencia no toca el objeto de antes', () => {
    store.open(library, emptySaved());
    const before = store.stale();
    store.dismissStale({ ...games[0], lastPlayed: 77 });
    expect(before).toEqual({});
    expect(store.stale()).toEqual({ 1: 77 });
  });

  it('un juego sin final deja de sugerirse al descartarlo, y sin logros consultados no hay logros', () => {
    store.open(library, {
      ...emptySaved(),
      store: { 2: { known: true, endless: true, reason: 'MMO' } },
      states: { 1: { status: 'pendiente', unlocked: 3, total: 10 }, 2: { status: 'pendiente' } },
    });
    expect(store.endless(2)?.reason).toBe('MMO');
    store.dismissed.set({ 2: true });
    expect(store.endless(2)).toBeNull();
    expect(store.achievements(1)).toEqual({ unlocked: 3, total: 10 });
    expect(store.achievements(2)).toBeNull();
  });

  it('lo que se guarda en el navegador usa las claves de siempre', () => {
    store.open(library, emptySaved());
    store.storeInfo.set({ 2: { known: true } });
    expect(store.saved().store).toEqual({ 2: { known: true } });
    expect(Object.keys(store.saved()).sort()).toEqual(Object.keys(emptySaved()).sort());
  });
});

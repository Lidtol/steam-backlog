import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Backlog } from '../backlog';
import { LibraryStore } from '../library-store';
import { Review, swipeDecision } from './review';

describe('Review', () => {
  let http: HttpTestingController;

  beforeEach(async () => {
    localStorage.clear();
    const games = [
      { appid: 1, name: 'Mucho', minutes: 600 },
      { appid: 2, name: 'Clasificado', minutes: 300 },
      { appid: 3, name: 'Poco', minutes: 60 },
      { appid: 4, name: 'Sin tocar', minutes: 0 },
    ];
    localStorage.setItem('sb:last', JSON.stringify({ q: 'x', steamid: '123', games, at: 1 }));
    localStorage.setItem('sb:123', JSON.stringify({ status: { 2: 'pasado' } }));
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(Backlog); // al crearse pregunta por la sesión y, si es la suya, sincroniza
    http.expectOne('/api/auth/me').flush({ steamid: '123', name: 'Yo' });
    await new Promise((r) => setTimeout(r));
    http.expectOne('/api/state').flush({ status: { 2: 'pasado' }, duels: {} });
    await new Promise((r) => setTimeout(r));
    // tras sincronizar consulta el enriquecimiento: ya está todo hecho, así que no vuelve a preguntar
    http.expectOne('/api/library/enrichment').flush({ pending: 0, done: 4, failed: 0 });
    await new Promise((r) => setTimeout(r));
    http.expectOne('/api/library/catalog').flush({});
  });

  afterEach(() => localStorage.clear());

  // los métodos son protected para la plantilla; en el test se llaman igual
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const create = () => TestBed.createComponent(Review).componentInstance as any;

  it('pregunta por los juegos con horas sin estado, de más a menos jugado', () => {
    const review = create();
    review.start();
    expect(review.queue().map((g: { appid: number }) => g.appid)).toEqual([1, 3]);
  });

  it('guarda "pasado" o el motivo de no habérselo pasado, y se puede deshacer', () => {
    const store = TestBed.inject(LibraryStore);
    const review = create();
    review.start();

    review.finished();
    expect(store.status()[1]).toBe('pasado');
    http.expectOne('/api/status?appid=1').flush({});

    review.notFinished();
    expect(review.askWhy()).toBe(true);
    review.answer('sin_final');
    expect(store.status()[3]).toBe('sin_final');
    http.expectOne('/api/status?appid=3').flush({});
    expect(review.current()).toBeNull();
    expect(review.answered()).toBe(2);

    review.undo(); // el juego 3 vuelve a no tener estado
    expect(store.status()[3]).toBeUndefined();
    const req = http.expectOne('/api/status?appid=3');
    expect(req.request.body).toEqual({ status: '' });
    req.flush({});
    expect(review.current().appid).toBe(3);
    http.match((r) => r.url === '/api/games/status'); // el estado que deduce el servidor no hace falta aquí
    http.verify();
  });

  it('deslizar decide por la distancia: a la derecha sí, a la izquierda no, poco no cuenta', () => {
    expect(swipeDecision(150)).toBe('si');
    expect(swipeDecision(-150)).toBe('no');
    expect(swipeDecision(40)).toBeNull();
    expect(swipeDecision(-40)).toBeNull();
  });

  // Un arrastre con el dedo o el ratón: los métodos solo leen la X y el puntero.
  const pointer = (clientX: number) => ({
    clientX,
    pointerId: 1,
    currentTarget: { setPointerCapture() {} },
  });

  it('soltar la tarjeta antes del umbral la devuelve a su sitio sin responder', () => {
    const review = create();
    review.start();
    review.onDown(pointer(200));
    review.onMove(pointer(240));
    review.onUp(pointer(240));
    expect(review.current().appid).toBe(1);
    expect(review.dragX()).toBe(0);
    expect(review.askWhy()).toBe(false);
  });

  it('deslizar o pulsar las flechas responde, con animación, a las dos preguntas', () => {
    vi.useFakeTimers();
    try {
      const store = TestBed.inject(LibraryStore);
      const review = create();
      review.start();

      // a la derecha con el dedo: me lo he pasado (tras la animación de salida)
      review.onDown(pointer(100));
      review.onMove(pointer(260));
      review.onUp(pointer(260));
      vi.advanceTimersByTime(300); // lo que tarda la tarjeta en salir, sin disparar otros temporizadores
      expect(store.status()[1]).toBe('pasado');
      http.expectOne('/api/status?appid=1').flush({});

      // flecha izquierda: no me lo he pasado; mientras la tarjeta se aparta, aún no pregunta
      review.onKey(new KeyboardEvent('keydown', { key: 'ArrowLeft' }));
      expect(review.stamp().text).toBe('No');
      expect(review.askWhy()).toBe(false);
      vi.advanceTimersByTime(300);
      expect(review.current().appid).toBe(3);
      expect(review.askWhy()).toBe(true);

      // pregunta del motivo: ← jugando, ↓ abandonado, → sin final; ↓ guarda «abandonado»
      review.onKey(new KeyboardEvent('keydown', { key: 'ArrowDown' }));
      review.onKey(new KeyboardEvent('keydown', { key: 'ArrowRight' })); // durante la animación no cuenta
      expect(review.stamp().text).toBe('Abandonado');
      vi.advanceTimersByTime(300);
      expect(store.status()[3]).toBe('abandonado');
      http.expectOne('/api/status?appid=3').flush({});
      expect(review.current()).toBeNull();
    } finally {
      vi.useRealTimers();
    }
    http.match((r) => r.url === '/api/games/status');
    http.verify();
  });
});

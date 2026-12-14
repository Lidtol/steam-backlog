import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Backlog } from '../backlog';
import { Roulette, SLOTS, spinPath, stepDelay } from './roulette';

const flush = () => new Promise((r) => setTimeout(r));

describe('spinPath y stepDelay', () => {
  it('da vueltas completas y acaba siempre en el elegido', () => {
    for (let w = 0; w < 5; w++) {
      const path = spinPath(5, w, 3);
      expect(path.length).toBe(3 * 5 + w + 1);
      expect(path.at(-1)).toBe(w);
      expect(path.slice(0, 5)).toEqual([0, 1, 2, 3, 4]);
    }
  });

  it('frena: cada paso dura lo mismo o más que el anterior', () => {
    const delays = Array.from({ length: 20 }, (_, i) => stepDelay(i, 20));
    expect(delays[0]).toBe(40);
    expect(delays.at(-1)).toBe(400);
    delays.slice(1).forEach((d, i) => expect(d).toBeGreaterThanOrEqual(delays[i]));
  });
});

describe('Roulette', () => {
  let http: HttpTestingController;
  const games = Array.from({ length: 7 }, (_, i) => ({ appid: i + 1, name: `Juego ${i + 1}`, minutes: 0 }));
  const scores = games
    .map((g) => ({ appid: g.appid, score: 1 - g.appid / 10, affinity: 0, reasons: [], duration: null }))
    .reverse(); // el servidor puntúa mejor los de appid alto

  async function open(status: Record<number, string> = {}) {
    localStorage.setItem('sb:last', JSON.stringify({ q: 'yo', steamid: '123', games, at: 1 }));
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(Backlog);
    http.expectOne('/api/auth/me').flush({ steamid: '123', name: 'Yo' });
    await flush();
    http.expectOne('/api/state').flush({ status, duels: {} });
    await flush();
    http.expectOne('/api/library/enrichment').flush({ pending: 0, done: 7, failed: 0 });
    await flush();
    http.expectOne('/api/library/catalog').flush({});
    await flush();
    const fixture = TestBed.createComponent(Roulette);
    await fixture.whenStable();
    return fixture;
  }

  const reduce = (on: boolean) =>
    vi.stubGlobal('matchMedia', (q: string) => ({ matches: on && q.includes('reduce') }));

  beforeEach(() => localStorage.clear());

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
    http.match((r) => r.url === '/api/games/status');
    http.verify();
    localStorage.clear();
  });

  it('con movimiento reducido elige directamente uno de los 5 mejores candidatos', async () => {
    reduce(true);
    vi.spyOn(Math, 'random').mockReturnValue(0.5); // la casilla 2 de 5
    const fixture = await open({ 6: 'pasado' }); // el 6 ya no es candidato
    const el = fixture.nativeElement as HTMLElement;
    el.querySelector<HTMLButtonElement>('.rl-info button')!.click();
    http.expectOne('/api/recommendations/backlog').flush(scores);
    await flush();
    await fixture.whenStable();

    const slots = [...el.querySelectorAll('.rl-slots li')].map((li) => li.textContent?.trim());
    expect(slots).toEqual(['Juego 7', 'Juego 5', 'Juego 4', 'Juego 3', 'Juego 2']);
    expect(slots.length).toBe(SLOTS);
    expect(el.querySelector('.rl-slots li.lit')?.textContent?.trim()).toBe('Juego 4');
    expect(el.querySelector('.rl-result')?.textContent).toContain('Te toca: Juego 4');
  });

  it('se puede repetir sin volver a pedir la lista', async () => {
    reduce(true);
    const random = vi.spyOn(Math, 'random').mockReturnValue(0);
    const fixture = await open();
    const el = fixture.nativeElement as HTMLElement;
    el.querySelector<HTMLButtonElement>('.rl-info button')!.click();
    http.expectOne('/api/recommendations/backlog').flush(scores);
    await flush();
    await fixture.whenStable();
    expect(el.querySelector('.rl-result')?.textContent).toContain('Juego 7');

    random.mockReturnValue(0.99);
    expect(el.querySelector('.rl-info button')?.textContent).toContain('Girar otra vez');
    el.querySelector<HTMLButtonElement>('.rl-info button')!.click();
    await flush();
    await fixture.whenStable();
    http.expectNone('/api/recommendations/backlog');
    expect(el.querySelector('.rl-result')?.textContent).toContain('Juego 3');
  });

  it('con movimiento, la luz recorre las casillas y se para en el elegido', async () => {
    reduce(false);
    vi.spyOn(Math, 'random').mockReturnValue(0.2); // la casilla 1
    const fixture = await open();
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const roulette = fixture.componentInstance as any;
    const lit: number[] = [];
    const set = roulette.lit.set.bind(roulette.lit);
    roulette.lit.set = (v: number) => {
      lit.push(v);
      set(v);
    };
    vi.useFakeTimers();
    const done: Promise<void> = roulette.spin();
    http.expectOne('/api/recommendations/backlog').flush(scores);
    await vi.runAllTimersAsync();
    await done;
    vi.useRealTimers();

    expect(lit.slice(0, 6)).toEqual([0, 1, 2, 3, 4, 0]);
    expect(lit.at(-1)).toBe(1);
    expect(roulette.winner().name).toBe('Juego 6');
    expect(roulette.spinning()).toBe(false);
  });

  it('si el servidor falla, lo dice', async () => {
    reduce(true);
    const fixture = await open();
    const el = fixture.nativeElement as HTMLElement;
    el.querySelector<HTMLButtonElement>('.rl-info button')!.click();
    http
      .expectOne('/api/recommendations/backlog')
      .flush({ error: 'caído' }, { status: 502, statusText: 'Bad Gateway' });
    await flush();
    await fixture.whenStable();
    expect(el.querySelector('[role="alert"]')?.textContent).toContain('No he podido preparar la ruleta');
  });
});

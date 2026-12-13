import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Backlog } from '../backlog';
import { Picker } from './picker';

const flush = () => new Promise((r) => setTimeout(r));

describe('Picker', () => {
  let http: HttpTestingController;
  const games = [
    { appid: 1, name: 'Mucho', minutes: 600 },
    { appid: 2, name: 'Pasado', minutes: 300 },
    { appid: 3, name: 'Poco', minutes: 60 },
  ];

  /** Tu biblioteca, ya sincronizada con el servidor (con esos estados) y con el enriquecimiento terminado. */
  async function mine(saved: object, status: Record<number, string> = { 2: 'pasado' }) {
    localStorage.setItem('sb:last', JSON.stringify({ q: 'yo', steamid: '123', games, at: 1 }));
    localStorage.setItem('sb:123', JSON.stringify(saved));
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(Backlog); // en la app la carga App al arrancar
    http.expectOne('/api/auth/me').flush({ steamid: '123', name: 'Yo' });
    await flush();
    http.expectOne('/api/state').flush({ status, duels: {} });
    await flush();
    http.expectOne('/api/library/enrichment').flush({ pending: 0, done: 3, failed: 0 });
    await flush();
    http.expectOne('/api/library/catalog').flush({});
    await flush();
  }

  beforeEach(() => localStorage.clear());

  afterEach(() => {
    http.match((r) => r.url === '/api/games/status');
    http.verify();
    localStorage.clear();
  });

  it('enseña la cola guardada al volver, sin los juegos que ya no son candidatos', async () => {
    await mine({ status: { 2: 'pasado' }, queue: [2, 3, 1], queueTag: 'Roguelike' });
    const fixture = TestBed.createComponent(Picker);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('#pk-queue h3')?.textContent).toBe('Tu cola · Roguelike');
    const names = [...el.querySelectorAll('#pk-list li')].map((li) => li.firstChild?.textContent?.trim());
    expect(names).toEqual(['Poco', 'Mucho']);
  });

  it('un torneo guarda cada duelo en el servidor y la cola en el navegador', async () => {
    await mine({ status: { 2: 'pasado' } });
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const picker = TestBed.createComponent(Picker).componentInstance as any;
    const run: Promise<void> = picker.startRun('');
    http.expectOne('/api/recommendations/backlog?short=false').flush([]);
    await flush();

    const { a, b } = picker.duel();
    picker.pick(b);
    await flush();
    const duel = http.expectOne('/api/duels');
    expect(duel.request.body).toEqual({ a: a.appid, b: b.appid, winner: b.appid });
    duel.flush(null);
    await run;
    TestBed.tick(); // localStorage lo escribe un effect de SyncService en la siguiente pasada de Angular

    const saved = JSON.parse(localStorage.getItem('sb:123')!);
    expect(saved.queue).toEqual([b.appid, a.appid]);
    expect(saved.queueTag).toBe('');
    expect(saved.duels).toEqual({ '1|3': b.appid });
    expect(picker.queue().map((g: { appid: number }) => g.appid)).toEqual([b.appid, a.appid]);
  });

  it('con el tiempo elegido solo entran los juegos que el servidor dice que caben', async () => {
    await mine({ status: { 2: 'pasado' } });
    const fixture = TestBed.createComponent(Picker);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    const select = el.querySelector<HTMLSelectElement>('.pk-time select')!;
    select.value = '1'; // una tarde
    select.dispatchEvent(new Event('change'));
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const picker = fixture.componentInstance as any;
    expect(picker.available()).toBe(4);

    const run: Promise<void> = picker.startRun('');
    const req = http.expectOne('/api/recommendations/backlog?short=false&hours=4');
    req.flush([{ appid: 3, score: 1, affinity: 1, reasons: [], duration: 2 }]); // el 1 no cabe
    await run;
    expect(picker.pool()).toEqual({ size: 1, of: 2, scored: true });
    expect(picker.queue().map((g: { appid: number }) => g.appid)).toEqual([3]);
  });

  it('si no cabe ninguno lo dice y no empieza el torneo', async () => {
    await mine({ status: { 2: 'pasado' } });
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const picker = TestBed.createComponent(Picker).componentInstance as any;
    picker.available.set(4);
    const run: Promise<void> = picker.startRun('');
    http.expectOne('/api/recommendations/backlog?short=false&hours=4').flush([]);
    await run;
    expect(picker.view()).toBe('setup');
    expect(picker.progress()).toContain('Ninguno de esos juegos cabe');
  });

  it('sin candidatos lo explica y no deja empezar un torneo', async () => {
    const done = { 1: 'pasado', 2: 'pasado', 3: 'abandonado' };
    await mine({ status: done }, done);
    const fixture = TestBed.createComponent(Picker);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent).toContain('No hay juegos candidatos');
    expect([...el.querySelectorAll('button')].some((b) => b.textContent?.startsWith('Libre'))).toBe(false);
  });
});

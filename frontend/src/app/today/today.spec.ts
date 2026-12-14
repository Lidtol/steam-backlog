import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Backlog } from '../backlog';
import { Today, today } from './today';

const flush = () => new Promise((r) => setTimeout(r));

describe('Today', () => {
  let http: HttpTestingController;
  const games = [
    { appid: 1, name: 'Hades', minutes: 600 },
    { appid: 2, name: 'Celeste', minutes: 60 },
    { appid: 3, name: 'Outer Wilds', minutes: 0 },
  ];
  const scores = [
    { appid: 2, score: 0.9, affinity: 0.8, reasons: ['Plataformas', 'Difícil'], duration: 9 },
    { appid: 1, score: 0.7, affinity: 0.6, reasons: [], duration: null },
    { appid: 3, score: 0.5, affinity: 0.4, reasons: ['Exploración'], duration: 20 },
  ];

  /** Tu biblioteca cargada y sincronizada; devuelve la portada de hoy ya con las recomendaciones. */
  async function open(saved: object = {}) {
    localStorage.setItem('sb:last', JSON.stringify({ q: 'yo', steamid: '123', games, at: 1 }));
    localStorage.setItem('sb:123', JSON.stringify(saved));
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(Backlog);
    http.expectOne('/api/auth/me').flush({ steamid: '123', name: 'Yo' });
    await flush();
    http.expectOne('/api/state').flush({ status: {}, duels: {} });
    await flush();
    http.expectOne('/api/library/enrichment').flush({ pending: 0, done: 3, failed: 0 });
    await flush();
    http.expectOne('/api/library/catalog').flush({});
    await flush();
    const fixture = TestBed.createComponent(Today);
    fixture.detectChanges();
    http.expectOne('/api/recommendations/backlog').flush(scores);
    await flush();
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  const name = (el: HTMLElement) => el.querySelector('.pick-name')?.textContent?.trim();
  const button = (el: HTMLElement, text: string) =>
    [...el.querySelectorAll<HTMLButtonElement>('.today-actions button')].find((b) =>
      b.textContent?.includes(text),
    )!;

  beforeEach(() => localStorage.clear());

  afterEach(() => {
    http.match((r) => r.url === '/api/games/status');
    http.verify();
    localStorage.clear();
  });

  it('enseña el mejor candidato con su porqué y lo que le queda', async () => {
    const el = await open();
    expect(name(el)).toBe('Celeste');
    expect(el.querySelector('.pick-why')?.textContent).toContain('Plataformas, Difícil');
    expect(el.querySelector('.pick-meta')?.textContent).toContain('≈ 9 h para pasarlo · te quedan ~8');
    expect(el.querySelector('a[href="/que-jugar"]')?.textContent).toContain('Elegir con duelos');
  });

  it('«Otro» pasa al siguiente y vuelve a empezar al llegar al final', async () => {
    const el = await open();
    const seen = [name(el)];
    for (let i = 0; i < 3; i++) {
      button(el, 'Otro').click();
      TestBed.tick();
      seen.push(name(el));
    }
    expect(seen).toEqual(['Celeste', 'Hades', 'Outer Wilds', 'Celeste']);
  });

  it('«Hoy no me apetece» lo quita hasta mañana, también al volver a la portada', async () => {
    const el = await open();
    button(el, 'Hoy no me apetece').click();
    TestBed.tick();
    expect(name(el)).toBe('Hades');
    expect(JSON.parse(localStorage.getItem('sb:today:123')!)).toEqual({ day: today(), appids: [2] });

    const again = TestBed.createComponent(Today);
    again.detectChanges();
    http.expectOne('/api/recommendations/backlog').flush(scores);
    await flush();
    await again.whenStable();
    expect(name(again.nativeElement)).toBe('Hades');
  });

  it('lo descartado otro día vuelve a salir', async () => {
    const el = await open();
    localStorage.setItem('sb:today:123', JSON.stringify({ day: '2001-01-01', appids: [2] }));
    const again = TestBed.createComponent(Today);
    again.detectChanges();
    http.expectOne('/api/recommendations/backlog').flush(scores);
    await flush();
    await again.whenStable();
    expect(name(again.nativeElement)).toBe('Celeste');
    expect(name(el)).toBe('Celeste');
  });

  it('si se descartan todos lo dice, y si el servidor falla deja reintentar', async () => {
    const el = await open();
    for (let i = 0; i < 3; i++) {
      button(el, 'Hoy no me apetece').click();
      TestBed.tick();
    }
    expect(el.textContent).toContain('No me queda ningún candidato para hoy');

    localStorage.clear();
    const broken = TestBed.createComponent(Today);
    broken.detectChanges();
    http
      .expectOne('/api/recommendations/backlog')
      .flush({ error: 'Steam no responde' }, { status: 502, statusText: 'Bad Gateway' });
    await flush();
    await broken.whenStable();
    const b = broken.nativeElement as HTMLElement;
    expect(b.querySelector('[role="alert"]')?.textContent).toContain('No he podido calcular');
    b.querySelector<HTMLButtonElement>('.today button')!.click();
    http.expectOne('/api/recommendations/backlog').flush(scores);
    await flush();
    await broken.whenStable();
    expect(name(b)).toBe('Celeste');
  });
});

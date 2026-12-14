import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Stats as StatsData } from '../api';
import { Auth } from '../auth';
import { LibraryStore, emptySaved } from '../library-store';
import { Stats } from './stats';

const flush = () => new Promise((r) => setTimeout(r));

const data: StatsData = {
  totals: { games: 12345, played: 400, hours: 2500.4 },
  history: [
    {
      date: '2026-11-27',
      counts: { sin_tocar: 50, pendiente: 5, jugando: 2, pasado: 10 },
      hours: 2400,
    },
    {
      date: '2026-11-28',
      counts: { sin_tocar: 48, pendiente: 5, jugando: 2, pasado: 12 },
      hours: 2450,
    },
    { date: '2026-11-29', counts: { sin_tocar: 47, jugando: 3, pasado: 14 }, hours: 2500.5 },
  ],
  hoursByTag: [
    { tag: 'Roguelike', hours: 800, games: 20 },
    { tag: 'Cozy', hours: 200, games: 8 },
  ],
  lastPlayedByYear: [
    { year: 2025, games: 30 },
    { year: 2026, games: 60 },
  ],
  taste: [
    { tag: 'Roguelike', weight: 1 },
    { tag: 'Deckbuilding', weight: 0.425 },
  ],
};

describe('Stats', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<Stats>;
  let el: HTMLElement;

  /** La pantalla con tu biblioteca ya cargada: así se ve al llegar desde otra pantalla de la app. */
  async function open() {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(Auth).me.set({ steamid: '123', name: 'Yo' });
    http.match('/api/auth/me');
    TestBed.inject(LibraryStore).open(
      { q: 'yo', steamid: '123', games: [{ appid: 1, name: 'Uno', minutes: 5 }], at: 1 },
      emptySaved(),
    );
    fixture = TestBed.createComponent(Stats);
    el = fixture.nativeElement;
    fixture.detectChanges();
    await flush();
  }

  /** Primero la foto de hoy y, cuando está, las estadísticas: si no, el gráfico no enseñaría el último cambio. */
  async function answer(stats: StatsData | { error: string }, status = 200) {
    http.expectOne({ method: 'PUT', url: '/api/stats/today' }).flush(null);
    await flush();
    const req = http.expectOne('/api/stats');
    if (status === 200) req.flush(stats);
    else req.flush(stats, { status, statusText: 'Error' });
    await flush();
    fixture.detectChanges();
    // con las estadísticas aparecen los retos del mes, que piden los suyos (aquí, ninguno)
    for (const r of http.match('/api/challenges')) r.flush([]);
    await flush();
    fixture.detectChanges();
  }

  afterEach(() => http.verify());

  it('sin tu biblioteca cargada no pide nada y dice dónde cargarla', async () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(Auth); // sin sesión: pregunta por ella al crearse
    http.match('/api/auth/me');
    fixture = TestBed.createComponent(Stats);
    fixture.detectChanges();
    await flush();

    expect(fixture.nativeElement.textContent).toContain('Ve a la biblioteca');
    http.expectNone('/api/stats');
  });

  it('guarda la foto de hoy antes de pedir las estadísticas', async () => {
    await open();
    expect(el.querySelector('[role="status"]')?.textContent).toContain('Calculando');
    http.expectNone('/api/stats'); // todavía no: falta que acabe la foto
    await answer(data);
    expect(el.querySelector('[role="status"]')).toBeNull();
  });

  it('enseña los totales, las barras y la tabla del historial', async () => {
    await open();
    await answer(data);

    const tiles = [...el.querySelectorAll('.st-tiles strong')].map((s) => s.textContent);
    expect(tiles).toEqual(['12.345', '400', '2500']); // en es-ES, con 4 cifras no se pone punto de miles

    // las barras son proporcionales a la mayor: Roguelike llena la suya y Cozy, la cuarta parte
    const bars = [...el.querySelectorAll<HTMLElement>('.st-block:not(#st-taste) .st-bars .st-bar')].map(
      (b) => b.style.width,
    );
    expect(bars).toEqual(['100%', '25%']);
    expect(el.querySelector('.st-bars')?.textContent).toContain('Roguelike');

    const years = [...el.querySelectorAll<HTMLElement>('.st-cols .st-bar')].map(
      (b) => b.style.height,
    );
    expect(years).toEqual(['50%', '100%']);

    // "Por jugar" suma sin tocar, pendientes y jugando; un estado que falta ese día cuenta como 0
    const rows = [...el.querySelectorAll('.st-table tbody tr')].map((tr) =>
      [...tr.querySelectorAll('td.num')].slice(0, 2).map((td) => td.textContent?.trim()),
    );
    expect(rows).toEqual([
      ['57', '10'],
      ['55', '12'],
      ['50', '14'],
    ]);
  });

  it('pinta el perfil de gustos con barras relativas a la etiqueta que más pesa', async () => {
    await open();
    await answer(data);
    const bars = [...el.querySelectorAll('#st-taste li')].map((li) => [
      li.querySelector('.st-label')?.textContent?.trim(),
      li.querySelector('.st-value')?.textContent?.trim(),
      (li.querySelector('.st-bar') as HTMLElement).style.width,
    ]);
    expect(bars).toEqual([
      ['Roguelike', '100 %', '100%'],
      ['Deckbuilding', '43 %', '42.5%'],
    ]);
  });

  it('con un solo día explica que la evolución sale con el tiempo', async () => {
    await open();
    await answer({
      ...data,
      history: data.history.slice(-1),
      hoursByTag: [],
      lastPlayedByYear: [],
      taste: [],
    });

    expect(el.textContent).toContain('Vuelve otro día para ver la evolución');
    expect(el.textContent).toContain('Aún no hay etiquetas');
    expect(el.textContent).toContain('Aún no sé qué te gusta');
    expect(el.textContent).toContain('Steam no ha dicho cuándo jugaste');
    expect(el.querySelector('path.st-line')).toBeNull(); // un punto suelto, sin línea
    expect(el.querySelectorAll('circle.st-dot')).toHaveLength(2);
  });

  it('si falla enseña el error del servidor y deja reintentar', async () => {
    await open();
    await answer({ error: 'No puedo calcular tus estadísticas' }, 500);

    expect(el.querySelector('[role="alert"]')?.textContent).toBe(
      'No puedo calcular tus estadísticas',
    );
    (el.querySelector('button') as HTMLButtonElement).click();
    await answer(data);
    expect(el.querySelector('[role="alert"]')).toBeNull();
    expect(el.querySelector('.st-tiles')).not.toBeNull();
  });

  it('debajo de la evolución están los retos del mes', async () => {
    await open();
    await answer(data);
    expect(el.querySelector('#st-challenges')?.textContent).toContain(
      'Aún no tienes ningún reto este mes',
    );
  });
});

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Auth } from '../auth';
import { LibraryStore, emptySaved } from '../library-store';
import { Compare, Comparison } from './compare';

const flush = () => new Promise((r) => setTimeout(r));

const result: Comparison = {
  steamid: '76561198000000006',
  compatibility: 64,
  commonCount: 25,
  common: [
    { appid: 1145360, name: 'Hades', myHours: 120, theirHours: 140 },
    { appid: 646570, name: 'Slay the Spire', myHours: 80, theirHours: 160 },
  ],
  forYou: [
    { appid: 250900, name: 'The Binding of Isaac', theirHours: 300, reasons: ['Roguelike', 'Action'] },
    { appid: 1794680, name: 'Vampire Survivors', theirHours: 45, reasons: [] },
  ],
};

describe('Compare', () => {
  let http: HttpTestingController;

  /** La pantalla con tu biblioteca ya cargada. */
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
    const fixture = TestBed.createComponent(Compare);
    await fixture.whenStable();
    return fixture;
  }

  async function submit(fixture: Awaited<ReturnType<typeof open>>, q: string) {
    const el = fixture.nativeElement as HTMLElement;
    el.querySelector<HTMLInputElement>('.cmp-form input')!.value = q;
    el.querySelector<HTMLFormElement>('.cmp-form')!.dispatchEvent(new Event('submit'));
    http.expectOne((r) => r.url === '/api/resolve' && r.params.get('q') === q).flush({ steamid: result.steamid });
    await flush();
  }

  afterEach(() => http.verify());

  it('busca el perfil y enseña la compatibilidad, los comunes y lo que te encajaría', async () => {
    const fixture = await open();
    await submit(fixture, 'pixelfan');
    const req = http.expectOne((r) => r.url === '/api/recommendations/compare');
    expect(req.request.params.get('steamid')).toBe(result.steamid);
    req.flush(result);
    await flush();
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;

    expect(el.querySelector('#cmp-title')?.textContent).toContain('Tú y pixelfan');
    expect(el.querySelector('.cmp-pct')?.textContent).toContain('64 % compatibles');
    expect(el.querySelector('[role="meter"]')?.getAttribute('aria-valuenow')).toBe('64');
    expect(el.querySelector('.cmp-verdict')?.textContent).toContain('Muy parecidos');
    expect(el.querySelector('#cmp-common')?.textContent).toContain('Juegos en común (25)');
    const rows = [...el.querySelectorAll('.cmp-block tbody tr')].map((tr) =>
      [...tr.querySelectorAll('td')].map((td) => td.textContent?.trim()),
    );
    expect(rows).toEqual([
      ['Hades', '120', '140'],
      ['Slay the Spire', '80', '160'],
    ]);
    expect(el.textContent).toContain('Solo los 2 a los que más horas le habéis echado');
    const picks = [...el.querySelectorAll('.cmp-picks li')];
    expect(picks.map((li) => li.querySelector('strong')?.textContent)).toEqual([
      'The Binding of Isaac',
      'Vampire Survivors',
    ]);
    expect(picks[0].querySelector('.cmp-why')?.textContent).toContain('Encaja por: Roguelike, Action');
    expect(picks[1].querySelector('.cmp-why')).toBeNull();
  });

  it('si el perfil es privado o no existe, enseña el error', async () => {
    const fixture = await open();
    await submit(fixture, 'privado');
    http
      .expectOne((r) => r.url === '/api/recommendations/compare')
      .flush({ error: 'Biblioteca vacía o privada.' }, { status: 409, statusText: 'Conflict' });
    await flush();
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('[role="alert"]')?.textContent).toContain('privada');
    expect(el.querySelector('.cmp-score')).toBeNull();
  });

  it('sin nada en común lo dice', async () => {
    const fixture = await open();
    await submit(fixture, 'nadie');
    http
      .expectOne((r) => r.url === '/api/recommendations/compare')
      .flush({ ...result, compatibility: 0, commonCount: 0, common: [], forYou: [] });
    await flush();
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('.cmp-verdict')?.textContent).toContain('Nada parecidos');
    expect(el.textContent).toContain('No tenéis ningún juego en común');
    expect(el.textContent).toContain('No ha jugado a nada que no tengas ya');
  });
});

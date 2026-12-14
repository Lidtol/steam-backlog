import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Backlog } from '../backlog';
import { Library } from './library';

const flush = () => new Promise((r) => setTimeout(r));

describe('Parecidos a este', () => {
  let http: HttpTestingController;
  const games = [
    { appid: 646570, name: 'Slay the Spire', minutes: 4800 },
    { appid: 1102190, name: 'Monster Train', minutes: 0 },
    { appid: 2379780, name: 'Balatro', minutes: 0 },
  ];

  /** La biblioteca abierta; con steamid '123' es la tuya (la sesión es la de 123). */
  async function open(steamid = '123') {
    localStorage.setItem('sb:last', JSON.stringify({ q: 'yo', steamid, games, at: 1 }));
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(Backlog);
    http.expectOne('/api/auth/me').flush({ steamid: '123', name: 'Yo' });
    await flush();
    if (steamid === '123') {
      http.expectOne('/api/state').flush({ status: {}, duels: {} });
      await flush();
      http.expectOne('/api/library/enrichment').flush({ pending: 0, done: 3, failed: 0 });
      await flush();
      http.expectOne('/api/library/catalog').flush({});
      await flush();
    }
    const fixture = TestBed.createComponent(Library);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  const likeButton = (el: HTMLElement, name: string) =>
    el.querySelector<HTMLButtonElement>(`button[aria-label="Juegos parecidos a ${name}"]`);

  beforeEach(() => {
    localStorage.clear();
    // jsdom no siempre trae los diálogos modales
    HTMLDialogElement.prototype.showModal ??= function (this: HTMLDialogElement) {
      this.setAttribute('open', '');
    };
    HTMLDialogElement.prototype.close ??= function (this: HTMLDialogElement) {
      this.removeAttribute('open');
    };
  });

  afterEach(() => {
    http.match(() => true); // lo que pida la tabla al cargarse (estados, duraciones...) no es de este test
    localStorage.clear();
  });

  it('abre un diálogo con los parecidos, cuánto se parecen y qué comparten', async () => {
    const el = await open();
    likeButton(el, 'Slay the Spire')!.click();
    const req = http.expectOne((r) => r.url === '/api/recommendations/like');
    expect(req.request.params.get('appid')).toBe('646570');
    TestBed.tick();
    const dialog = el.querySelector<HTMLDialogElement>('#like-this')!;
    expect(dialog.open).toBe(true);
    expect(dialog.querySelector('h2')?.textContent).toContain('Parecidos a Slay the Spire');
    expect(dialog.textContent).toContain('Buscando parecidos');

    req.flush([
      { appid: 1102190, similarity: 0.93, shared: ['Deckbuilding', 'Card Game'] },
      { appid: 2379780, similarity: 0.6, shared: ['Roguelike'] },
      { appid: 999, similarity: 0.5, shared: [] }, // ya no está en la biblioteca cargada
    ]);
    await flush();
    TestBed.tick();

    const items = [...dialog.querySelectorAll('.like-list li')].map((li) =>
      [...li.children].map((c) => c.textContent?.trim()).join(' | '),
    );
    expect(items).toEqual([
      'Monster Train | 93 % parecido | En común: Deckbuilding, Card Game',
      'Balatro | 60 % parecido | En común: Roguelike',
    ]);
  });

  it('sin parecidos lo explica, y si el servidor falla da el error', async () => {
    const el = await open();
    likeButton(el, 'Balatro')!.click();
    http.expectOne((r) => r.url === '/api/recommendations/like').flush([]);
    await flush();
    TestBed.tick();
    const dialog = el.querySelector<HTMLDialogElement>('#like-this')!;
    expect(dialog.textContent).toContain('No encuentro nada parecido');

    likeButton(el, 'Monster Train')!.click();
    http
      .expectOne((r) => r.url === '/api/recommendations/like')
      .flush({ error: 'Ese juego no está en tu biblioteca.' }, { status: 404, statusText: 'Not Found' });
    await flush();
    TestBed.tick();
    expect(dialog.querySelector('[role="alert"]')?.textContent).toContain('No he podido buscar parecidos');
  });

  it('en la biblioteca de otra persona no hay botón', async () => {
    const el = await open('456');
    expect(el.querySelector('#table')).toBeTruthy();
    expect(likeButton(el, 'Slay the Spire')).toBeNull();
  });
});

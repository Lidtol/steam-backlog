import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SimilarResult } from '../api';
import { Auth } from '../auth';
import { LibraryStore, emptySaved } from '../library-store';
import { Similar, becauseText, sourceText, tagsText } from './similar';

const flush = () => new Promise((r) => setTimeout(r));

describe('becauseText', () => {
  it('explica con los dos juegos que manda el servidor', () => {
    expect(becauseText(['Hades', 'Dead Cells'])).toBe('Porque se parece a Hades y Dead Cells');
  });

  it('con uno solo, sin «y»', () => {
    expect(becauseText(['Hades'])).toBe('Porque se parece a Hades');
  });

  it('sin juegos parecidos no dice nada', () => {
    expect(becauseText([])).toBe('');
  });
});

describe('sourceText', () => {
  it('dice de dónde sale cada recomendación', () => {
    expect(sourceText('vecinos')).toBe('Perfiles parecidos');
    expect(sourceText('contenido')).toBe('Por lo que juegas');
  });
});

describe('tagsText', () => {
  it('enumera las etiquetas que encajan', () => {
    expect(tagsText(['Cozy', 'Relaxing', 'Pixel Graphics'])).toBe('Encaja con: Cozy, Relaxing y Pixel Graphics');
    expect(tagsText(['Cozy'])).toBe('Encaja con: Cozy');
  });

  it('sin etiquetas no dice nada', () => {
    expect(tagsText([])).toBe('');
  });
});

describe('Similar', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<Similar>;
  let el: HTMLElement;

  const result: SimilarResult = {
    neighbors: 3,
    weight: 0.6,
    games: [
      {
        appid: 10,
        name: 'Dead Cells',
        score: 0.9,
        source: 'vecinos',
        players: 2,
        hours: 35.4,
        because: ['Hades'],
        tags: [],
      },
      {
        appid: 20,
        name: 'Stardew Valley',
        score: 0.5,
        source: 'contenido',
        players: 0,
        hours: 0,
        because: [],
        tags: ['Cozy', 'Farming'],
      },
    ],
  };

  /**
   * La pantalla con tu biblioteca cargada. Cada test usa su propio SteamID: el último resultado se guarda fuera del
   * componente (para no recalcularlo al volver) y, con el mismo, no se volvería a pedir.
   */
  async function open(steamid: string) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(Auth).me.set({ steamid, name: 'Yo' });
    http.match('/api/auth/me');
    TestBed.inject(LibraryStore).open(
      { q: 'yo', steamid, games: [{ appid: 1, name: 'Hades', minutes: 600 }], at: 1 },
      emptySaved(),
    );
    await render();
  }

  async function render() {
    fixture = TestBed.createComponent(Similar);
    el = fixture.nativeElement;
    fixture.detectChanges();
    await flush();
  }

  async function answer(
    body: SimilarResult | { error: string },
    status = 200,
    opinions: Record<number, string> = {},
  ) {
    http.match('/api/feedback').forEach((r) => r.flush(opinions));
    const req = http.expectOne('/api/recommendations/similar');
    if (status === 200) req.flush(body);
    else req.flush(body, { status, statusText: 'Error' });
    await flush();
    fixture.detectChanges();
  }

  afterEach(() => http.verify());

  it('pide las recomendaciones y explica de dónde sale cada una', async () => {
    await open('201');
    expect(el.querySelector('[role="status"]')?.textContent).toContain('Buscando perfiles parecidos');
    await answer(result);

    expect(el.querySelector('.sim-status')?.textContent).toContain('Comparado con 3 perfiles parecidos');
    const items = [...el.querySelectorAll('.sim-list li')];
    expect(items.map((li) => li.querySelector('strong')?.textContent)).toEqual([
      'Dead Cells',
      'Stardew Valley',
    ]);
    expect(items[0].textContent).toContain('Perfiles parecidos');
    expect(items[0].textContent).toContain('Porque se parece a Hades');
    expect(items[0].textContent).toContain('Lo ha jugado 2 perfiles parecidos · media de 35 h');
    expect(items[1].textContent).toContain('Por lo que juegas');
    expect(items[1].textContent).toContain('Encaja con: Cozy y Farming');
    expect(items[1].textContent).not.toContain('Lo ha jugado'); // nadie parecido lo ha jugado
    expect(items[0].querySelector('a')?.getAttribute('href')).toBe(
      'https://store.steampowered.com/app/10',
    );
  });

  it('«Me gusta» se guarda y se puede desmarcar; los que ya te gustaban salen marcados', async () => {
    await open('210');
    await answer(result, 200, { 20: 'like' });
    const like = (i: number) => el.querySelectorAll<HTMLButtonElement>('.sim-fb')[i].querySelector('button')!;
    expect(like(1).getAttribute('aria-pressed')).toBe('true');
    expect(like(1).textContent).toContain('Te gusta');
    expect(like(0).getAttribute('aria-pressed')).toBe('false');

    like(0).click();
    const put = http.expectOne((r) => r.url === '/api/feedback' && r.method === 'PUT');
    expect(put.request.params.get('appid')).toBe('10');
    expect(put.request.body).toEqual({ opinion: 'like' });
    put.flush(null, { status: 204, statusText: 'No Content' });
    await flush();
    fixture.detectChanges();
    expect(like(0).getAttribute('aria-pressed')).toBe('true');

    like(0).click();
    const undo = http.expectOne((r) => r.url === '/api/feedback' && r.method === 'PUT');
    expect(undo.request.body).toEqual({ opinion: '' });
    undo.flush(null, { status: 204, statusText: 'No Content' });
    await flush();
    fixture.detectChanges();
    expect(like(0).getAttribute('aria-pressed')).toBe('false');
  });

  it('«No me interesa» lo quita de la lista y se puede deshacer', async () => {
    await open('211');
    await answer(result);
    el.querySelector<HTMLButtonElement>('button[aria-label="No me interesa Dead Cells"]')!.click();
    const put = http.expectOne((r) => r.url === '/api/feedback' && r.method === 'PUT');
    expect(put.request.body).toEqual({ opinion: 'dislike' });
    put.flush(null, { status: 204, statusText: 'No Content' });
    await flush();
    fixture.detectChanges();
    const names = () => [...el.querySelectorAll('.sim-list strong')].map((s) => s.textContent);
    expect(names()).toEqual(['Stardew Valley']);
    expect(el.querySelector('.sim-fb-msg')?.textContent).toContain('Quitado: Dead Cells');

    el.querySelector<HTMLButtonElement>('.sim-fb-msg button')!.click();
    const undo = http.expectOne((r) => r.url === '/api/feedback' && r.method === 'PUT');
    expect(undo.request.body).toEqual({ opinion: '' });
    undo.flush(null, { status: 204, statusText: 'No Content' });
    await flush();
    fixture.detectChanges();
    expect(names()).toEqual(['Dead Cells', 'Stardew Valley']); // en su sitio
  });

  it('si no se puede guardar «No me interesa», el juego vuelve y se dice', async () => {
    await open('212');
    await answer(result);
    el.querySelector<HTMLButtonElement>('button[aria-label="No me interesa Dead Cells"]')!.click();
    http
      .expectOne((r) => r.url === '/api/feedback' && r.method === 'PUT')
      .flush({ error: 'caído' }, { status: 502, statusText: 'Bad Gateway' });
    await flush();
    fixture.detectChanges();
    http.expectNone((r) => r.url === '/api/feedback' && r.method === 'PUT'); // no se «deshace» en el servidor
    expect([...el.querySelectorAll('.sim-list strong')].map((s) => s.textContent)).toContain('Dead Cells');
    expect(el.querySelector('.sim-fb-msg')?.textContent?.trim()).toBe('');
    expect(el.querySelector('[role="alert"]')?.textContent).toContain('No se ha podido guardar tu opinión');
  });

  it('sin perfiles parecidos lo dice y recomienda solo por contenido', async () => {
    await open('202');
    await answer({ ...result, neighbors: 0, games: [result.games[1]] });
    expect(el.querySelector('.sim-status')?.textContent).toContain(
      'No he encontrado perfiles parecidos al tuyo',
    );
  });

  it('sin nada que recomendar explica por qué', async () => {
    await open('203');
    await answer({ neighbors: 0, weight: 0, games: [] });
    expect(el.textContent).toContain('Todavía no sé qué te gusta');
    expect(el.querySelector('.sim-list')).toBeNull();
  });

  it('si falla enseña el error y deja reintentar', async () => {
    await open('204');
    await answer({ error: 'Steam ha limitado las peticiones' }, 429);
    expect(el.querySelector('[role="alert"]')?.textContent).toBe('Steam ha limitado las peticiones');

    (el.querySelector('button') as HTMLButtonElement).click();
    await answer(result);
    expect(el.querySelector('[role="alert"]')).toBeNull();
    expect(el.querySelectorAll('.sim-list li')).toHaveLength(2);
  });

  it('al volver a la pantalla no repite el cálculo, pero «Actualizar» sí', async () => {
    await open('205');
    await answer(result);
    fixture.destroy();

    await render(); // como al volver a /descubrir desde otra pantalla
    http.expectNone('/api/recommendations/similar');
    expect(el.querySelectorAll('.sim-list li')).toHaveLength(2);

    const update = [...el.querySelectorAll('button')].find((b) => b.textContent === 'Actualizar')!;
    update.click();
    await answer({ ...result, games: [result.games[0]] });
    expect(el.querySelectorAll('.sim-list li')).toHaveLength(1);
  });
});

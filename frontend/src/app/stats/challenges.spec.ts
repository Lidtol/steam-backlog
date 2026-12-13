import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Challenge } from '../api';
import { Challenges } from './challenges';

const flush = () => new Promise((r) => setTimeout(r));

const pasar: Challenge = {
  month: '2026-12',
  kind: 'pasar',
  label: 'Pasar 3 juegos',
  target: 3,
  progress: 1,
  done: false,
};
const horas: Challenge = {
  month: '2026-12',
  kind: 'horas',
  label: 'Jugar 20 horas',
  target: 20,
  progress: 26,
  done: true,
};

describe('Challenges', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<Challenges>;
  let el: HTMLElement;

  async function open(list: Challenge[]) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Challenges);
    el = fixture.nativeElement;
    fixture.detectChanges();
    await flush();
    http.expectOne({ method: 'GET', url: '/api/challenges' }).flush(list);
    await settle();
  }

  async function settle() {
    await flush();
    fixture.detectChanges();
  }

  afterEach(() => http.verify());

  it('enseña cada reto con su progreso y los cumplidos aparte', async () => {
    await open([pasar, horas]);

    const rows = [...el.querySelectorAll('.ch-list li')];
    expect(rows.map((r) => r.querySelector('.ch-label')?.textContent)).toEqual([
      'Pasar 3 juegos',
      'Jugar 20 horas',
    ]);
    expect(rows[0].querySelector('.ch-count')?.textContent?.trim()).toBe('1 de 3 · 33 %');
    expect(rows[1].classList).toContain('ch-done');
    expect(rows[1].querySelector('.ch-count')?.textContent?.trim()).toBe('¡Conseguido! (26)');
    // la barra no se sale aunque se pase del objetivo
    expect(rows[1].querySelector('progress')?.value).toBe(20);
  });

  it('crea un reto con el tipo y el objetivo elegidos', async () => {
    await open([]);
    expect(el.textContent).toContain('Aún no tienes ningún reto este mes');

    const kind = el.querySelector<HTMLSelectElement>('#ch-kind')!;
    kind.value = 'horas';
    kind.dispatchEvent(new Event('change'));
    const target = el.querySelector<HTMLInputElement>('#ch-target')!;
    target.value = '20';
    target.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(el.querySelector('.ch-form button')?.textContent?.trim()).toBe('Añadir reto');

    el.querySelector<HTMLFormElement>('.ch-form')!.dispatchEvent(new Event('submit'));
    const req = http.expectOne({ method: 'PUT', url: '/api/challenges' });
    expect(req.request.body).toEqual({ kind: 'horas', target: 20 });
    req.flush([{ ...horas, progress: 4, done: false }]);
    await settle();

    expect(el.querySelector('.ch-label')?.textContent).toBe('Jugar 20 horas');
    // ya hay uno de horas: volver a enviarlo cambia el objetivo
    expect(el.querySelector('.ch-form button')?.textContent?.trim()).toBe('Cambiar el objetivo');
  });

  it('un objetivo fuera de 1–1000 se ajusta antes de enviarlo', async () => {
    await open([]);
    const target = el.querySelector<HTMLInputElement>('#ch-target')!;
    target.value = '5000';
    target.dispatchEvent(new Event('change'));
    el.querySelector<HTMLFormElement>('.ch-form')!.dispatchEvent(new Event('submit'));
    const req = http.expectOne({ method: 'PUT', url: '/api/challenges' });
    expect(req.request.body).toEqual({ kind: 'pasar', target: 1000 });
    req.flush([]);
    await settle();
  });

  it('quita un reto', async () => {
    await open([pasar, horas]);
    el.querySelector<HTMLButtonElement>('[aria-label="Quitar el reto «Pasar 3 juegos»"]')!.click();
    const req = http.expectOne(
      (r) => r.method === 'DELETE' && r.urlWithParams === '/api/challenges?kind=pasar',
    );
    req.flush(null, { status: 204, statusText: 'No Content' });
    await settle();
    expect([...el.querySelectorAll('.ch-label')].map((l) => l.textContent)).toEqual([
      'Jugar 20 horas',
    ]);
  });

  it('si el servidor no lo acepta, dice por qué', async () => {
    await open([]);
    el.querySelector<HTMLFormElement>('.ch-form')!.dispatchEvent(new Event('submit'));
    http
      .expectOne({ method: 'PUT', url: '/api/challenges' })
      .flush({ error: 'target tiene que estar entre 1 y 1000.' }, { status: 400, statusText: 'Bad' });
    await settle();
    expect(el.querySelector('[role="alert"]')?.textContent).toBe(
      'target tiene que estar entre 1 y 1000.',
    );
  });
});

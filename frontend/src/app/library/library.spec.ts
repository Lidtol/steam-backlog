import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Library } from './library';

describe('Library', () => {
  beforeEach(async () => {
    localStorage.clear();
    await TestBed.configureTestingModule({
      imports: [Library],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    }).compileComponents();
  });

  afterEach(() => localStorage.clear());

  it('sin sesión ni biblioteca, el formulario está a la vista', async () => {
    const fixture = TestBed.createComponent(Library);
    TestBed.inject(HttpTestingController)
      .expectOne('/api/auth/me')
      .flush({ steamid: null, name: null });
    await new Promise((r) => setTimeout(r));
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('#q')).toBeTruthy();
    expect(el.querySelector('details.other')).toBeNull(); // sin sesión no hay nada que pasar a segundo plano
    expect(el.querySelector('#table')).toBeNull(); // la tabla aparece al cargar una biblioteca
  });

  it('ordena la tabla con el desplegable y recuerda el orden al volver', async () => {
    const games = [
      { appid: 1, name: 'Celeste', minutes: 600 },
      { appid: 2, name: 'Hollow Knight', minutes: 5000 },
      { appid: 3, name: 'Abzû', minutes: 0 },
    ];
    localStorage.setItem('sb:last', JSON.stringify({ q: 'yo', steamid: '123', games, at: 1 }));
    const names = (el: HTMLElement) =>
      [...el.querySelectorAll('#table tbody td.game')].map((td) => td.textContent?.trim());

    const fixture = TestBed.createComponent(Library);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(names(el)).toEqual(['Hollow Knight', 'Celeste', 'Abzû']); // por horas, como siempre

    const sort = el.querySelector<HTMLSelectElement>('#sort')!;
    sort.value = 'nombre';
    sort.dispatchEvent(new Event('change'));
    await fixture.whenStable();
    expect(names(el)).toEqual(['Abzû', 'Celeste', 'Hollow Knight']);
    expect(localStorage.getItem('sb:sort')).toBe('nombre');

    // Otra visita a /biblioteca: sale ya ordenada por nombre
    const again = TestBed.createComponent(Library);
    await again.whenStable();
    expect(names(again.nativeElement)).toEqual(['Abzû', 'Celeste', 'Hollow Knight']);
  });
});

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { App } from './app';

describe('App', () => {
  beforeEach(async () => {
    localStorage.clear();
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    }).compileComponents();
  });

  it('sin sesión ofrece iniciar sesión y enlaza todas las pantallas', async () => {
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    TestBed.inject(HttpTestingController)
      .expectOne('/api/auth/me')
      .flush({ steamid: null, name: null });
    await new Promise((r) => setTimeout(r));
    await fixture.whenStable();

    expect(el.querySelector('.session button')?.textContent).toContain('Iniciar sesión con Steam');
    const links = [...el.querySelectorAll('nav a')].map((a) => a.getAttribute('href'));
    expect(links).toEqual(['/', '/biblioteca', '/que-jugar', '/descubrir', '/comparar', '/estadisticas']);
  });
});

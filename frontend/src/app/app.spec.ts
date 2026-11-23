import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { App } from './app';

describe('App', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();
  });

  it('muestra el formulario para cargar la biblioteca', async () => {
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('h1')?.textContent).toContain('Tu backlog de Steam');
    expect(el.querySelector('#q')).toBeTruthy();
    expect(el.querySelector('#table')).toBeNull(); // la tabla aparece al cargar una biblioteca
    TestBed.inject(HttpTestingController)
      .expectOne('/api/auth/me')
      .flush({ steamid: null, name: null });
    await new Promise((r) => setTimeout(r));
    await fixture.whenStable();
    expect(el.querySelector('.session button')?.textContent).toContain('Iniciar sesión con Steam');
  });
});

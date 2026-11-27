import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Auth } from './auth';

/** Lo que haya en localStorage, por clave. */
const stored = () => {
  const out: Record<string, string> = {};
  for (let i = 0; i < localStorage.length; i++) {
    const key = localStorage.key(i)!;
    out[key] = localStorage.getItem(key)!;
  }
  return out;
};

describe('Auth', () => {
  let http: HttpTestingController;
  let auth: Auth;

  beforeEach(async () => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(Auth);
    http.expectOne('/api/auth/me').flush({ steamid: '123', name: 'Alguien' });
    await auth.ready;
    // lo que deja la app tras usarla: la última biblioteca cargada (la tuya o la de otro) y tus estados
    localStorage.setItem('sb:last', JSON.stringify({ q: 'yo', steamid: '123', games: [], at: 1 }));
    localStorage.setItem('sb:123', JSON.stringify({ status: { 620: 'pasado' } }));
    localStorage.setItem('sb:456', JSON.stringify({ status: {} }));
    localStorage.setItem('otra-app', 'no es nuestra');
  });

  afterEach(() => {
    http.verify();
    localStorage.clear();
  });

  it('tras cerrar sesión no queda nada del usuario en localStorage', async () => {
    const done = auth.logout();
    http
      .expectOne({ method: 'POST', url: '/api/auth/logout' })
      .flush(null, { status: 204, statusText: 'No Content' });
    await done;

    expect(stored()).toEqual({ 'otra-app': 'no es nuestra' }); // lo de otras webs del mismo origen no se toca
    expect(auth.steamid()).toBeNull();
  });

  it('si el servidor no cierra la sesión, no se borra nada', async () => {
    const done = auth.logout();
    http.expectOne('/api/auth/logout').flush(null, { status: 0, statusText: 'Unknown Error' });
    await expect(done).rejects.toThrow();

    expect(Object.keys(stored())).toContain('sb:123');
    expect(auth.steamid()).toBe('123');
  });

  it('borrar mis datos los borra del servidor y de este navegador', async () => {
    const done = auth.deleteAccount();
    http
      .expectOne({ method: 'DELETE', url: '/api/me' })
      .flush(null, { status: 204, statusText: 'No Content' });
    await done;

    expect(stored()).toEqual({ 'otra-app': 'no es nuestra' });
    expect(auth.steamid()).toBeNull();
  });
});

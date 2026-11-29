import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { authGuard } from './auth.guard';
import { Notices } from './notices';

describe('authGuard', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  /** Lanza el guard como lo haría el router al entrar en /estadisticas. */
  const run = () =>
    TestBed.runInInjectionContext(() =>
      authGuard({} as ActivatedRouteSnapshot, { url: '/estadisticas' } as RouterStateSnapshot),
    ) as Promise<boolean | UrlTree>;

  it('no decide hasta saber si hay sesión: en la primera carga no redirige por error', async () => {
    let decided = false;
    const result = run().then((r) => ((decided = true), r));
    await new Promise((r) => setTimeout(r));
    expect(decided).toBe(false); // el servidor aún no ha dicho quién soy

    http.expectOne('/api/auth/me').flush({ steamid: '123', name: 'Alguien' });
    expect(await result).toBe(true);
  });

  it('sin sesión manda a la portada y explica por qué', async () => {
    const result = run();
    http.expectOne('/api/auth/me').flush({ steamid: null, name: null });
    const tree = await result;

    expect(tree).toBeInstanceOf(UrlTree);
    expect(TestBed.inject(Router).serializeUrl(tree as UrlTree)).toBe('/');
    expect(TestBed.inject(Notices).message()).toBe('Inicia sesión con Steam para usar esto.');
  });

  it('si el servidor no responde, cuenta como sin sesión', async () => {
    const result = run();
    http.expectOne('/api/auth/me').flush(null, { status: 0, statusText: 'Unknown Error' });
    expect(await result).toBeInstanceOf(UrlTree);
  });
});

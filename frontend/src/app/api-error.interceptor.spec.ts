import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Api, ApiError } from './api';
import { apiErrorInterceptor } from './api-error.interceptor';
import { Auth } from './auth';
import { Notices } from './notices';

describe('apiErrorInterceptor', () => {
  let http: HttpTestingController;
  let api: Api;
  let auth: Auth;
  let notices: Notices;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    api = TestBed.inject(Api);
    auth = TestBed.inject(Auth);
    notices = TestBed.inject(Notices);
    http.expectOne('/api/auth/me').flush({ steamid: '123', name: 'Alguien' });
    await auth.ready;
  });

  afterEach(() => {
    http.verify();
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
  });

  /** Hace una petición que falla con la respuesta dada y devuelve el error que le llega a quien llamó. */
  async function failWith(
    status: number,
    body: object | string | null,
    headers: Record<string, string> = {},
  ): Promise<ApiError> {
    const req = api.get('/api/stats');
    http.expectOne('/api/stats').flush(body, { status, statusText: 'Error', headers });
    return req.then(
      () => {
        throw new Error('debía fallar');
      },
      (e: unknown) => e as ApiError,
    );
  }

  it('quien llama recibe un ApiError con el mensaje del servidor en español', async () => {
    const e = await failWith(400, { error: 'El parámetro «explore» tiene que ser un número.' });
    expect(e).toBeInstanceOf(ApiError);
    expect(e.status).toBe(400);
    expect(e.message).toBe('El parámetro «explore» tiene que ser un número.');
    expect(notices.message()).toBe(''); // un 400 lo enseña la pantalla que lo pidió, no un aviso general
  });

  it('si el servidor está caído, lo dice en español', async () => {
    const e = await failWith(0, null);
    expect(e.message).toBe('No puedo conectar con el servidor. ¿Está en marcha?');
  });

  it('un 429 avisa en un solo sitio de cuánto hay que esperar', async () => {
    const e = await failWith(
      429,
      { error: 'Vas muy rápido: espera 42 s y vuelve a intentarlo.', retryAfter: 42 },
      { 'Retry-After': '42' },
    );
    expect(e.retryAfter).toBe(42);
    expect(notices.message()).toBe('Vas muy rápido: espera 42 s y vuelve a intentarlo.');
  });

  it('un 429 sin nuestro JSON (de un proxy) también avisa, con la cabecera Retry-After', async () => {
    await failWith(429, '<html>Too Many Requests</html>', { 'Retry-After': '30' });
    expect(notices.message()).toBe('Vas muy rápido: espera 30 s y vuelve a intentarlo.');
  });

  it('un 401 con sesión: la sesión se da por cerrada, se avisa y se vuelve a la portada', async () => {
    const router = TestBed.inject(Router);
    const go = vi.spyOn(router, 'navigateByUrl').mockResolvedValue(true);

    const e = await failWith(401, { error: 'Inicia sesión con Steam para usar esto.' });

    expect(e.status).toBe(401);
    expect(auth.steamid()).toBeNull();
    expect(notices.message()).toBe('Tu sesión ha caducado. Vuelve a iniciar sesión con Steam.');
    expect(go).toHaveBeenCalledWith('/');
  });

  it('un 401 sin sesión no dice que haya caducado nada', async () => {
    auth.me.set({ steamid: null, name: null });
    const go = vi.spyOn(TestBed.inject(Router), 'navigateByUrl');

    await failWith(401, { error: 'Inicia sesión con Steam para usar esto.' });

    expect(notices.message()).toBe('');
    expect(go).not.toHaveBeenCalled();
  });

  it('no rompe el CSRF: los POST siguen llevando el token de la cookie', async () => {
    document.cookie = 'XSRF-TOKEN=abc; path=/';
    const done = api.post('/api/duels', { a: 1, b: 2, winner: 1 });
    const req = http.expectOne('/api/duels');
    expect(req.request.headers.get('X-XSRF-TOKEN')).toBe('abc');
    req.flush(null);
    await done;
  });
});

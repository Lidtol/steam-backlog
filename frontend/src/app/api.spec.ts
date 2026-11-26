import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Api, ApiError } from './api';

describe('Api', () => {
  let http: HttpTestingController;
  let api: Api;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    api = TestBed.inject(Api);
  });

  afterEach(() => http.verify());

  async function failWith(
    status: number,
    body: object | string,
    headers: Record<string, string> = {},
  ): Promise<ApiError> {
    const req = api.get('/api/recommendations/backlog', { explore: 'abc' });
    http
      .expectOne((r) => r.url === '/api/recommendations/backlog')
      .flush(body, { status, statusText: 'Bad Request', headers });
    return req.then(
      () => {
        throw new Error('debía fallar');
      },
      (e: ApiError) => e,
    );
  }

  it('enseña el mensaje del servidor en un 400, no «Bad Request»', async () => {
    const e = await failWith(400, { error: 'El parámetro «explore» tiene que ser un número.' });
    expect(e).toBeInstanceOf(ApiError);
    expect(e.status).toBe(400);
    expect(e.message).toBe('El parámetro «explore» tiene que ser un número.');
  });

  it('enseña el mensaje genérico del servidor en un 500', async () => {
    const e = await failWith(500, { error: 'Algo ha fallado en el servidor. Inténtalo de nuevo en un rato.' });
    expect(e.status).toBe(500);
    expect(e.message).toBe('Algo ha fallado en el servidor. Inténtalo de nuevo en un rato.');
  });

  it('si la respuesta no trae nuestro JSON, avisa sin enseñar el texto técnico', async () => {
    const e = await failWith(400, '<html>Bad Request</html>');
    expect(e.message).toBe('El servidor respondió 400 de forma inesperada');
  });

  it('en un 429 lee la espera del JSON del servidor', async () => {
    const e = await failWith(
      429,
      { error: 'Vas muy rápido: espera 42 s y vuelve a intentarlo.', retryAfter: 42 },
      { 'Retry-After': '42' },
    );
    expect(e.status).toBe(429);
    expect(e.retryAfter).toBe(42);
    expect(e.message).toContain('42 s');
  });

  it('si el 429 no trae nuestro JSON, la espera sale de la cabecera Retry-After', async () => {
    const e = await failWith(429, '<html>Too Many Requests</html>', { 'Retry-After': '30' });
    expect(e.retryAfter).toBe(30);
  });
});

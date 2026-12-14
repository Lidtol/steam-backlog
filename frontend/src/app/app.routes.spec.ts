import { Location } from '@angular/common';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Title } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { apiErrorInterceptor } from './api-error.interceptor';
import { App } from './app';
import { routes } from './app.routes';

const ME = '123';
const games = [
  { appid: 1, name: 'Celeste', minutes: 600 },
  { appid: 2, name: 'Hollow Knight', minutes: 5000 },
];

describe('Rutas', () => {
  let http: HttpTestingController;
  let router: Router;
  let fixture: ComponentFixture<App>;
  let el: HTMLElement;

  /** Arranca la app como al abrir la web, con la sesión que diga el servidor. */
  async function start(steamid: string | null, lastLoaded = ME) {
    localStorage.setItem('sb:last', JSON.stringify({ q: lastLoaded, steamid: lastLoaded, games, at: 1 }));
    fixture = TestBed.createComponent(App);
    el = fixture.nativeElement;
    router.initialNavigation(); // lo hace bootstrapApplication al arrancar; sin esto el router no oye el botón atrás
    http.expectOne('/api/auth/me').flush({ steamid, name: steamid && 'Alguien' });
    await settle();
  }

  /** Deja que terminen las promesas, la navegación y el pintado. */
  async function settle() {
    for (let i = 0; i < 3; i++) {
      await new Promise((r) => setTimeout(r));
      await fixture.whenStable();
    }
  }

  async function go(url: string) {
    await router.navigateByUrl(url);
    await settle();
  }

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter(routes),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
  });

  afterEach(() => localStorage.clear()); // las demás peticiones (estados, duraciones...) se quedan sin responder

  it('cada pantalla tiene su URL, su título y su h1', async () => {
    await start(ME);
    const pages: [string, string, string][] = [
      ['/', 'Steam Backlog', 'Tu backlog de Steam'],
      ['/biblioteca', 'Biblioteca · Steam Backlog', 'Tu biblioteca'],
      ['/que-jugar', '¿Qué juego hoy? · Steam Backlog', '¿Qué juego me apetece pasarme ahora?'],
      ['/descubrir', 'Descubrir · Steam Backlog', '¿Qué juegos me recomiendas?'],
      ['/comparar', 'Comparar · Steam Backlog', 'Comparar con un amigo'],
      ['/estadisticas', 'Estadísticas · Steam Backlog', 'Estadísticas'],
    ];
    for (const [url, title, h1] of pages) {
      await go(url);
      expect(router.url).toBe(url);
      expect(TestBed.inject(Title).getTitle()).toBe(title);
      expect(el.querySelectorAll('h1').length).toBe(1);
      expect(el.querySelector('h1')?.textContent).toContain(h1);
    }
  });

  it('tras navegar, el foco va al h1 de la pantalla nueva', async () => {
    await start(ME);
    await go('/biblioteca');
    await go('/estadisticas');
    expect(document.activeElement).toBe(el.querySelector('h1'));
    expect(document.activeElement?.textContent).toContain('Estadísticas');
  });

  it('el botón atrás vuelve a la pantalla anterior', async () => {
    await start(ME);
    await go('/biblioteca');
    await go('/estadisticas');
    TestBed.inject(Location).back();
    await settle();
    expect(router.url).toBe('/biblioteca');
    expect(el.querySelector('h1')?.textContent).toContain('Tu biblioteca');
  });

  it('sin sesión, una pantalla privada manda a la portada con un aviso', async () => {
    await start(null);
    await go('/estadisticas');
    expect(router.url).toBe('/');
    expect(el.querySelector('#notice')?.textContent).toContain('Inicia sesión con Steam para usar esto.');
  });

  it('tras iniciar sesión, se carga sola tu biblioteca aunque la última fuera de otro', async () => {
    await start(ME, '456');
    http.expectOne((r) => r.url === '/api/resolve' && r.params.get('q') === ME).flush({ steamid: ME });
    await settle();
    http.expectOne((r) => r.url === '/api/games' && r.params.get('steamid') === ME).flush(games);
    await go('/biblioteca');

    expect(el.querySelectorAll('#table tbody tr').length).toBe(2);
    // el formulario para ver otra biblioteca sigue ahí, pero recogido
    const other = el.querySelector<HTMLDetailsElement>('details.other');
    expect(other?.open).toBe(false);
    expect(other?.querySelector('#q')).toBeTruthy();
  });
});

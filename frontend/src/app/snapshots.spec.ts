import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Auth } from './auth';
import { LibraryStore, emptySaved } from './library-store';
import { Snapshots } from './snapshots';

describe('Snapshots', () => {
  let http: HttpTestingController;
  let snapshots: Snapshots;

  beforeEach(() => {
    vi.useFakeTimers();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    snapshots = TestBed.inject(Snapshots);
    TestBed.inject(Auth).me.set({ steamid: '123', name: 'Yo' });
    http.match('/api/auth/me');
    TestBed.inject(LibraryStore).open(
      { q: 'yo', steamid: '123', games: [{ appid: 1, name: 'Uno', minutes: 5 }], at: 1 },
      emptySaved(),
    );
  });

  afterEach(() => {
    vi.useRealTimers();
    http.verify();
  });

  it('espera 2 s sin cambios antes de pedir la foto', async () => {
    snapshots.schedule();
    await vi.advanceTimersByTimeAsync(1500);
    snapshots.schedule(); // otro cambio: vuelve a esperar
    await vi.advanceTimersByTimeAsync(1999);
    http.expectNone('/api/stats/today');
    await vi.advanceTimersByTimeAsync(1);
    http.expectOne('/api/stats/today').flush(null);
  });

  it('si el servidor falla no pasa nada: ya se guardará con el próximo cambio', async () => {
    const saving = snapshots.save();
    http
      .expectOne('/api/stats/today')
      .flush({ error: 'Caído' }, { status: 500, statusText: 'Error' });
    await expect(saving).resolves.toBeUndefined();
  });

  it('no la pide si la biblioteca no es tuya', async () => {
    TestBed.inject(Auth).me.set({ steamid: '999', name: 'Otra' });
    await snapshots.save();
    http.expectNone('/api/stats/today');
  });
});

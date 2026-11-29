import { SortInfo, aboutTime, ago, sortGames } from './games';

describe('textos de tiempo', () => {
  it('escribe el tiempo que falta en palabras', () => {
    expect(aboutTime(40)).toBe('menos de un minuto');
    expect(aboutTime(70)).toBe('un minuto');
    expect(aboutTime(660)).toBe('unos 11 min');
    expect(aboutTime(2 * 3600 + 100)).toBe('unas 2 h');
  });

  it('dice hace cuánto se jugó', () => {
    const now = Date.UTC(2026, 10, 16);
    const s = (days: number) => now / 1000 - days * 86400;
    expect(ago(0, now)).toBe('');
    expect(ago(s(0.5), now)).toBe('hoy');
    expect(ago(s(10), now)).toBe('hace 10 días');
    expect(ago(s(200), now)).toBe('hace 7 meses');
    expect(ago(s(800), now)).toBe('hace 2 años');
  });
});

describe('sortGames', () => {
  // Hollow: muchas horas, todo conseguido y pasado · Celeste: pocas horas, la mitad, jugando, el más corto
  // Abzû: sin jugar, sin logros ni duración · Dota: sin final y sin logros consultados
  const games = [
    { appid: 1, name: 'Hollow Knight', minutes: 5000, lastPlayed: 300 },
    { appid: 2, name: 'Celeste', minutes: 600, lastPlayed: 900 },
    { appid: 3, name: 'Abzû', minutes: 0, lastPlayed: 0 },
    { appid: 4, name: 'Dota 2', minutes: 9000, lastPlayed: 100 },
  ];
  const info: Record<number, SortInfo> = {
    1: { status: 'pasado', ach: { unlocked: 63, total: 63 }, duration: 27 },
    2: { status: 'jugando', ach: { unlocked: 20, total: 40 }, duration: 8 },
    3: { status: 'sin_tocar', ach: { unlocked: 0, total: 0 }, duration: null },
    4: { status: 'sin_final', ach: null, duration: 120 },
  };
  const order = (sort: Parameters<typeof sortGames>[1]) =>
    sortGames(games, sort, (g) => info[g.appid]).map((g) => g.name);

  it('por horas, en los dos sentidos', () => {
    expect(order('horas')).toEqual(['Dota 2', 'Hollow Knight', 'Celeste', 'Abzû']);
    expect(order('horas_asc')).toEqual(['Abzû', 'Celeste', 'Hollow Knight', 'Dota 2']);
  });

  it('por nombre, con las reglas del español', () => {
    expect(order('nombre')).toEqual(['Abzû', 'Celeste', 'Dota 2', 'Hollow Knight']);
  });

  it('por última partida, con los que nunca has jugado al final', () => {
    expect(order('reciente')).toEqual(['Celeste', 'Hollow Knight', 'Dota 2', 'Abzû']);
  });

  it('por porcentaje de logros, con los que no tienen o no se saben al final', () => {
    expect(order('logros')).toEqual(['Hollow Knight', 'Celeste', 'Abzû', 'Dota 2']);
  });

  it('por duración, con los que no tienen estimación al final en los dos sentidos', () => {
    expect(order('corto')).toEqual(['Celeste', 'Hollow Knight', 'Dota 2', 'Abzû']);
    expect(order('largo')).toEqual(['Dota 2', 'Hollow Knight', 'Celeste', 'Abzû']);
  });

  it('por estado: primero los pasados y, dentro de cada estado, los más jugados', () => {
    const tied: Record<number, SortInfo> = { ...info, 2: { ...info[2], status: 'pasado' } };
    expect(sortGames(games, 'estado', (g) => tied[g.appid]).map((g) => g.name)).toEqual([
      'Hollow Knight', // pasado, 5000 min
      'Celeste', // pasado, 600 min
      'Abzû', // sin tocar
      'Dota 2', // sin final
    ]);
  });

  it('no cambia la lista original', () => {
    order('nombre');
    expect(games[0].name).toBe('Hollow Knight');
  });
});

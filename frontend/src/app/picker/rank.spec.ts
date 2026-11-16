import { Game } from '../api';
import { rank } from './rank';

const game = (appid: number): Game => ({ appid, name: `Juego ${appid}`, minutes: 0 });

async function collect(items: Game[], memo: Record<string, number> = {}) {
  let asked = 0;
  // Siempre prefiere el appid más alto, así el orden esperado es descendente.
  const ask = async (a: Game, b: Game) => (asked++, a.appid > b.appid ? a : b);
  const out: number[] = [];
  for await (const g of rank(items, ask, memo, () => {})) out.push(g.appid);
  return { out, asked };
}

describe('rank', () => {
  it('ordena según las respuestas de los duelos', async () => {
    const { out } = await collect([3, 7, 1, 9, 4].map(game));
    expect(out).toEqual([9, 7, 4, 3, 1]);
  });

  it('no repite duelos ya respondidos', async () => {
    const memo = {};
    const items = [5, 2, 8, 6].map(game);
    await collect(items, memo);
    const again = await collect(items, memo);
    expect(again.asked).toBe(0);
  });

  it('avisa de cada duelo nuevo, y solo de los nuevos', async () => {
    const memo = {};
    const seen: string[] = [];
    const ask = async (a: Game, b: Game) => (a.appid > b.appid ? a : b);
    const record = (a: Game, b: Game, w: Game) => seen.push(`${a.appid}-${b.appid}:${w.appid}`);
    for await (const _ of rank([1, 2, 3].map(game), ask, memo, record));
    expect(seen.length).toBe(Object.keys(memo).length);
    seen.length = 0;
    for await (const _ of rank([1, 2, 3].map(game), ask, memo, record));
    expect(seen).toEqual([]);
  });

  it('funciona con listas vacías y de un elemento', async () => {
    expect((await collect([])).out).toEqual([]);
    expect((await collect([game(1)])).out).toEqual([1]);
  });
});

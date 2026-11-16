import { Game } from '../api';

// <rank>
// Ordena con duelos (torneo con repetición): el primero sale tras n-1 duelos y cada siguiente cuesta unos log n.
// Las respuestas se guardan en memo, así que nunca se repite un duelo. `record` avisa de cada respuesta nueva.
export async function* rank(
  items: Game[],
  ask: (a: Game, b: Game) => Promise<Game>,
  memo: Record<string, number>,
  record: (a: Game, b: Game, winner: Game) => void,
): AsyncGenerator<Game> {
  const size = 2 ** Math.ceil(Math.log2(items.length || 1));
  const tree: (Game | null)[] = new Array(size * 2).fill(null);
  items.forEach((g, i) => (tree[size + i] = g));
  const duel = async (a: Game | null, b: Game | null) => {
    if (!a || !b) return a || b;
    const k = a.appid < b.appid ? `${a.appid}|${b.appid}` : `${b.appid}|${a.appid}`;
    if (memo[k] === undefined) {
      const winner = await ask(a, b);
      memo[k] = winner.appid;
      record(a, b, winner);
    }
    return memo[k] === a.appid ? a : b;
  };
  for (let i = size - 1; i >= 1; i--) tree[i] = await duel(tree[2 * i], tree[2 * i + 1]);
  while (tree[1]) {
    const champ: Game = tree[1];
    yield champ;
    let i = tree.indexOf(champ, size);
    tree[i] = null;
    for (i >>= 1; i >= 1; i >>= 1) tree[i] = await duel(tree[2 * i], tree[2 * i + 1]);
  }
}
// </rank>

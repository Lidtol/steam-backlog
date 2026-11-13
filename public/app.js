const STATUS = { sin_tocar: "Sin tocar", pendiente: "Pendiente", jugando: "Jugando", pasado: "Pasado", abandonado: "Abandonado", sin_final: "Sin final" };
const $ = (s) => document.querySelector(s);
const esc = (s) => s.replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);

let steamid, games = [], saved = { status: {}, ach: {}, store: {}, tags: {}, duels: {}, queue: [], queueTag: "" };

const persist = () => localStorage.setItem(`sb:${steamid}`, JSON.stringify(saved));

// Estado manual si existe; si no, se deduce de horas y logros.
function statusOf(g) {
  if (saved.status[g.appid]) return saved.status[g.appid];
  const a = saved.ach[g.appid];
  if (a && a.total > 0 && a.achieved === a.total && !saved.store[g.appid]?.endless) return "pasado";
  return g.minutes === 0 ? "sin_tocar" : "pendiente";
}

// Pide al servidor y lee el JSON, con mensajes entendibles si está caído o no responde con JSON.
async function request(url) {
  let res;
  try {
    res = await fetch(url);
  } catch {
    throw new Error("No puedo conectar con el servidor. ¿Está en marcha?");
  }
  try {
    return { res, data: await res.json() };
  } catch {
    throw new Error(`El servidor respondió ${res.status} de forma inesperada`);
  }
}

async function api(url) {
  const { res, data } = await request(url);
  if (!res.ok) throw new Error(data?.error || "Error inesperado");
  return data;
}

$("#form").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("#msg").textContent = "Cargando…";
  try {
    steamid = (await api(`/api/resolve?q=${encodeURIComponent($("#q").value)}`)).steamid;
    games = (await api(`/api/games?steamid=${steamid}`)).sort((a, b) => b.minutes - a.minutes);
    saved = { status: {}, ach: {}, store: {}, tags: {}, duels: {}, queue: [], queueTag: "", ...JSON.parse(localStorage.getItem(`sb:${steamid}`) || "{}") };
    $("#msg").textContent = "";
    $("#summary").hidden = $("#table").hidden = false;
    $("#filter").innerHTML = `<option value="">Todos los estados</option>` +
      Object.entries(STATUS).map(([k, v]) => `<option value="${k}">${v}</option>`).join("");
    render();
  } catch (err) {
    $("#msg").textContent = err.message;
  }
});

function render() {
  const counts = Object.fromEntries(Object.keys(STATUS).map((k) => [k, 0]));
  games.forEach((g) => counts[statusOf(g)]++);

  const withEnd = games.length - counts.sin_final;
  const pct = withEnd ? Math.round((counts.pasado / withEnd) * 100) : 0;
  $("#headline").textContent = `${counts.pasado} pasados de ${withEnd} juegos con final (${pct} %)` +
    (counts.sin_final ? `, ${counts.sin_final} sin final` : "");
  $("#bar").innerHTML = Object.keys(STATUS)
    .map((k) => `<span style="flex-grow:${counts[k]};background:var(--${k})"></span>`).join("");
  $("#legend").innerHTML = Object.entries(STATUS)
    .map(([k, v]) => `<li><i style="background:var(--${k})"></i>${v} ${counts[k]}</li>`).join("");

  const term = $("#search").value.toLowerCase();
  const filter = $("#filter").value;
  $("tbody").innerHTML = games
    .filter((g) => g.name.toLowerCase().includes(term) && (!filter || statusOf(g) === filter))
    .slice(0, 300)
    .map((g) => {
      const a = saved.ach[g.appid];
      const st = statusOf(g);
      const hint = saved.store[g.appid];
      const sug = !saved.status[g.appid] && hint?.endless
        ? `<div class="sug">Parece un juego sin final${hint.reason ? ` (${esc(hint.reason)})` : ""}
            <button data-accept="${g.appid}">Marcar sin final</button>
            <button data-dismiss="${g.appid}" aria-label="Descartar sugerencia">✕</button></div>` : "";
      return `<tr>
        <td class="game"><img loading="lazy" alt="" src="https://cdn.cloudflare.steamstatic.com/steam/apps/${g.appid}/capsule_184x69.jpg" onerror="this.style.visibility='hidden'">${esc(g.name)}</td>
        <td>${(g.minutes / 60).toFixed(1)}</td>
        <td>${a ? (a.total ? `${a.achieved}/${a.total}` : "—") : ""}</td>
        <td><select data-app="${g.appid}" aria-label="Estado de ${esc(g.name)}">
          ${Object.entries(STATUS).map(([k, v]) => `<option value="${k}"${k === st ? " selected" : ""}>${v}</option>`).join("")}
        </select>${sug}</td></tr>`;
    }).join("");
}

$("tbody").addEventListener("change", (e) => {
  saved.status[e.target.dataset.app] = e.target.value;
  persist();
  render();
});
$("#search").addEventListener("input", render);
$("#filter").addEventListener("change", render);

// Consulta logros de los juegos con horas, 4 peticiones a la vez. Se vuelven a consultar los que
// se han jugado desde la última consulta (se guardan los minutos de ese momento).
$("#check").addEventListener("click", async () => {
  const todo = games.filter((g) => g.minutes > 0 && saved.ach[g.appid]?.minutes !== g.minutes);
  const total = todo.length;
  let done = 0;
  let error = null;
  $("#check").disabled = true;
  const worker = async () => {
    while (todo.length && !error) {
      const g = todo.pop();
      try {
        const a = await api(`/api/achievements?steamid=${steamid}&appid=${g.appid}`);
        saved.ach[g.appid] = { total: a.total, achieved: a.achieved, minutes: g.minutes };
        persist();
        $("#progress").textContent = `Logros: ${++done}/${total}`;
      } catch (err) {
        error ??= err; // los demás terminan su petición en curso y paran
      }
    }
  };
  await Promise.all([worker(), worker(), worker(), worker()]);
  $("#progress").textContent = error
    ? `Detenido en ${done}/${total}: ${error.message}. Lo ya consultado se ha guardado.`
    : `Listo: logros de ${done} juegos consultados.`;
  $("#check").disabled = false;
  render();
});

// Aceptar o descartar la sugerencia de "sin final".
$("tbody").addEventListener("click", (e) => {
  const { accept, dismiss } = e.target.dataset;
  if (accept) saved.status[accept] = "sin_final";
  else if (dismiss) saved.store[dismiss] = { ...saved.store[dismiss], endless: false };
  else return;
  persist();
  render();
});

// Consulta la tienda de Steam (límite aproximado de 200 peticiones cada 5 min): una a una y parando si Steam limita.
$("#detect").addEventListener("click", async () => {
  const todo = games.filter((g) => !saved.store[g.appid]);
  const total = todo.length;
  let done = 0;
  $("#detect").disabled = true;
  try {
    while (todo.length) {
      const g = todo.shift(); // primero los más jugados
      saved.store[g.appid] = await storeApi(`/api/storeinfo?appid=${g.appid}`, (m) => ($("#progress").textContent = m));
      persist();
      $("#progress").textContent = `Tienda: ${++done}/${total}`;
    }
    const n = games.filter((g) => saved.store[g.appid]?.endless).length;
    $("#progress").textContent = `Listo: ${n} sugerencias.`;
  } catch (err) {
    $("#progress").textContent = `Detenido en ${done}/${total}: ${err.message}. Lo ya consultado se ha guardado.`;
  }
  $("#detect").disabled = false;
  persist();
  render();
});

// ---------- ¿Qué juego me apetece pasarme ahora? ----------
const CANDIDATE = ["sin_tocar", "pendiente", "jugando"];
const HIDE = new Set(["Singleplayer", "Multiplayer"]); // etiquetas demasiado generales para elegir ánimo
const STOP = Symbol("stop");
let rejectAsk = null;

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const candidates = () => games.filter((g) => CANDIDATE.includes(statusOf(g)));
const show = (id) => ["#pk-setup", "#pk-duel"].forEach((s) => ($(s).hidden = s !== id));

// <rank>
// Ordena con duelos (torneo con repetición): el primero sale tras n-1 duelos y cada siguiente cuesta unos log n.
// Las respuestas se guardan en memo, así que nunca se repite un duelo.
async function* rank(items, ask, memo) {
  const size = 2 ** Math.ceil(Math.log2(items.length || 1));
  const tree = new Array(size * 2).fill(null);
  items.forEach((g, i) => (tree[size + i] = g));
  const duel = async (a, b) => {
    if (!a || !b) return a || b;
    const k = a.appid < b.appid ? `${a.appid}|${b.appid}` : `${b.appid}|${a.appid}`;
    if (memo[k] === undefined) {
      memo[k] = (await ask(a, b)).appid;
      persist();
    }
    return memo[k] === a.appid ? a : b;
  };
  for (let i = size - 1; i >= 1; i--) tree[i] = await duel(tree[2 * i], tree[2 * i + 1]);
  while (tree[1]) {
    const champ = tree[1];
    yield champ;
    let i = tree.indexOf(champ, size);
    tree[i] = null;
    for (i >>= 1; i >= 1; i >>= 1) tree[i] = await duel(tree[2 * i], tree[2 * i + 1]);
  }
}
// </rank>

function renderSetup() {
  show("#pk-setup");
  const c = candidates();
  const missing = c.filter((g) => !saved.tags[g.appid]);
  const counts = {};
  c.forEach((g) => (saved.tags[g.appid] || []).forEach((t) => (counts[t] = (counts[t] || 0) + 1)));
  const top = Object.entries(counts).filter(([t]) => !HIDE.has(t)).sort((a, b) => b[1] - a[1]).slice(0, 14);
  $("#pk-info").textContent = c.length
    ? `${c.length} juegos candidatos (sin tocar, pendientes y en curso). Elige una etiqueta de Steam o ve libre.` +
      (missing.length ? ` Faltan las etiquetas de ${missing.length} juegos.` : "")
    : "No hay juegos candidatos: todos están pasados, abandonados o sin final.";
  $("#pk-load").hidden = !missing.length;
  $("#pk-chips").innerHTML = c.length
    ? `<button data-tag="">Libre (${c.length})</button>` +
      top.map(([t, n]) => `<button data-tag="${esc(t)}">${esc(t)} (${n})</button>`).join("")
    : "";
  renderQueue();
}

function renderQueue() {
  const items = saved.queue.map((id) => games.find((g) => g.appid === id)).filter((g) => g && CANDIDATE.includes(statusOf(g)));
  $("#pk-queue").hidden = !items.length;
  $("#pk-queue-title").textContent = "Tu cola" + (saved.queueTag ? ` · ${saved.queueTag}` : "");
  $("#pk-list").innerHTML = items.map((g) => `<li>${esc(g.name)} <small>${(g.minutes / 60).toFixed(1)} h</small></li>`).join("");
}

function card(g) {
  const tags = (saved.tags[g.appid] || []).slice(0, 3).join(", ");
  return `<img alt="" src="https://cdn.cloudflare.steamstatic.com/steam/apps/${g.appid}/header.jpg" onerror="this.style.visibility='hidden'">
    <strong>${esc(g.name)}</strong><span>${(g.minutes / 60).toFixed(1)} h${tags ? " · " + esc(tags) : ""}</span>`;
}

async function startRun(tag) {
  const pool = candidates().filter((g) => !tag || (saved.tags[g.appid] || []).includes(tag));
  for (let i = pool.length - 1; i > 0; i--) { // orden aleatorio para que los primeros duelos no dependan del orden de la lista
    const j = Math.floor(Math.random() * (i + 1));
    [pool[i], pool[j]] = [pool[j], pool[i]];
  }
  saved.queue = [];
  saved.queueTag = tag;
  show("#pk-duel");
  let n = 0;
  const ask = (a, b) => {
    $("#pk-a").innerHTML = card(a);
    $("#pk-b").innerHTML = card(b);
    $("#pk-count").textContent = `Duelo ${++n}: ¿cuál te apetece más ahora?`;
    return new Promise((resolve, reject) => {
      $("#pk-a").onclick = () => resolve(a);
      $("#pk-b").onclick = () => resolve(b);
      rejectAsk = reject;
    });
  };
  try {
    for await (const g of rank(pool, ask, saved.duels)) {
      saved.queue.push(g.appid);
      persist();
      renderQueue();
    }
  } catch (e) {
    if (e !== STOP) throw e;
  } finally {
    rejectAsk = null;
    persist();
    renderSetup();
  }
}

$("#pick").addEventListener("click", () => { $("#picker").showModal(); renderSetup(); });
$("#pk-close").addEventListener("click", () => $("#picker").close());
$("#picker").addEventListener("close", () => rejectAsk?.(STOP));
$("#pk-stop").addEventListener("click", () => rejectAsk?.(STOP));
$("#pk-chips").addEventListener("click", (e) => {
  if (e.target.dataset.tag !== undefined) startRun(e.target.dataset.tag);
});

// Etiquetas de la tienda: una a una, parando si Steam limita las peticiones.
$("#pk-load").addEventListener("click", async () => {
  const todo = candidates().filter((g) => !saved.tags[g.appid]);
  const total = todo.length;
  let done = 0;
  $("#pk-load").disabled = true;
  try {
    while (todo.length) {
      const g = todo.shift();
      saved.tags[g.appid] = (await storeApi(`/api/tags?appid=${g.appid}`, (m) => ($("#pk-progress").textContent = " " + m))).tags;
      persist();
      $("#pk-progress").textContent = ` Etiquetas: ${++done}/${total}`;
    }
    $("#pk-progress").textContent = "";
  } catch (err) {
    $("#pk-progress").textContent = ` Detenido en ${done}/${total}: ${err.message}. Lo ya consultado se ha guardado.`;
  }
  $("#pk-load").disabled = false;
  persist();
  renderSetup();
});

// <storeapi>
// Pide a la tienda a través del servidor. Si Steam limita (429), espera lo que indique el servidor y reintenta.
async function storeApi(url, setMsg) {
  for (;;) {
    const { res, data } = await request(url);
    if (res.ok) return data;
    if (res.status !== 429) throw new Error(data?.error || "Error inesperado");
    for (let s = data?.retryAfter || 300; s > 0; s--) {
      setMsg(`Steam ha limitado las peticiones. Reanudo en ${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`);
      await sleep(1000);
    }
  }
}
// </storeapi>

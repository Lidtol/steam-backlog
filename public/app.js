const STATUS = { sin_tocar: "Sin tocar", pendiente: "Pendiente", jugando: "Jugando", pasado: "Pasado", abandonado: "Abandonado" };
const $ = (s) => document.querySelector(s);
const esc = (s) => s.replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);

let steamid, games = [], saved = { status: {}, ach: {} };

const persist = () => localStorage.setItem(`sb:${steamid}`, JSON.stringify(saved));

// Estado manual si existe; si no, se deduce de horas y logros.
function statusOf(g) {
  if (saved.status[g.appid]) return saved.status[g.appid];
  const a = saved.ach[g.appid];
  if (a && a.total > 0 && a.achieved === a.total) return "pasado";
  return g.minutes === 0 ? "sin_tocar" : "pendiente";
}

async function api(url) {
  const res = await fetch(url);
  const data = await res.json();
  if (!res.ok) throw new Error(data.error || "Error inesperado");
  return data;
}

$("#form").addEventListener("submit", async (e) => {
  e.preventDefault();
  $("#msg").textContent = "Cargando…";
  try {
    steamid = (await api(`/api/resolve?q=${encodeURIComponent($("#q").value)}`)).steamid;
    games = (await api(`/api/games?steamid=${steamid}`)).sort((a, b) => b.minutes - a.minutes);
    saved = { status: {}, ach: {}, ...JSON.parse(localStorage.getItem(`sb:${steamid}`) || "{}") };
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

  $("#headline").textContent = `${games.length} juegos, ${counts.pasado} pasados (${Math.round((counts.pasado / games.length) * 100)} %)`;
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
      return `<tr>
        <td class="game"><img loading="lazy" alt="" src="https://cdn.cloudflare.steamstatic.com/steam/apps/${g.appid}/capsule_184x69.jpg" onerror="this.style.visibility='hidden'">${esc(g.name)}</td>
        <td>${(g.minutes / 60).toFixed(1)}</td>
        <td>${a ? (a.total ? `${a.achieved}/${a.total}` : "—") : ""}</td>
        <td><select data-app="${g.appid}" aria-label="Estado de ${esc(g.name)}">
          ${Object.entries(STATUS).map(([k, v]) => `<option value="${k}"${k === st ? " selected" : ""}>${v}</option>`).join("")}
        </select></td></tr>`;
    }).join("");
}

$("tbody").addEventListener("change", (e) => {
  saved.status[e.target.dataset.app] = e.target.value;
  persist();
  render();
});
$("#search").addEventListener("input", render);
$("#filter").addEventListener("change", render);

// Consulta logros de los juegos con horas, 4 peticiones a la vez.
$("#check").addEventListener("click", async () => {
  const todo = games.filter((g) => g.minutes > 0 && !saved.ach[g.appid]);
  const total = todo.length;
  let done = 0;
  const worker = async () => {
    while (todo.length) {
      const g = todo.pop();
      saved.ach[g.appid] = await api(`/api/achievements?steamid=${steamid}&appid=${g.appid}`);
      $("#progress").textContent = `Logros: ${++done}/${total}`;
    }
  };
  await Promise.all([worker(), worker(), worker(), worker()]);
  persist();
  render();
});

import express from "express";
import { readFileSync, writeFileSync } from "node:fs";

const KEY = process.env.STEAM_API_KEY;
if (!KEY) {
  console.error("Falta STEAM_API_KEY. Copia .env.example a .env y rellénala.");
  process.exit(1);
}

const app = express();
app.use(express.static("public"));

const API = "https://api.steampowered.com";
const steam = async (path, params) => {
  const url = `${API}/${path}/?${new URLSearchParams({ key: KEY, format: "json", ...params })}`;
  const res = await fetch(url);
  const body = await res.json().catch(() => null);
  if (!res.ok) throw Object.assign(new Error(`Steam respondió ${res.status}`), { status: res.status, body });
  if (!body) throw new Error("Respuesta inesperada de Steam");
  return body;
};

const STEAMID = /^\d{17}$/;
const APPID = /^\d{1,10}$/;
const bad = (res, msg) => res.status(400).json({ error: msg });

// Acepta SteamID64, URL de perfil o nombre personalizado (vanity).
app.get("/api/resolve", async (req, res) => {
  const q = String(req.query.q || "").trim();
  const direct = q.match(/steamcommunity\.com\/profiles\/(\d{17})/)?.[1] || (/^\d{17}$/.test(q) ? q : null);
  if (direct) return res.json({ steamid: direct });
  const vanity = q.match(/steamcommunity\.com\/id\/([^/?#]+)/)?.[1] || q;
  try {
    const { response } = await steam("ISteamUser/ResolveVanityURL/v1", { vanityurl: vanity });
    if (response.success !== 1) return res.status(404).json({ error: "No encuentro ese perfil." });
    res.json({ steamid: response.steamid });
  } catch (e) {
    res.status(502).json({ error: e.message });
  }
});

app.get("/api/games", async (req, res) => {
  const steamid = String(req.query.steamid || "");
  if (!STEAMID.test(steamid)) return bad(res, "steamid no válido: deben ser 17 dígitos.");
  try {
    const { response } = await steam("IPlayerService/GetOwnedGames/v1", {
      steamid,
      include_appinfo: 1,
      include_played_free_games: 1,
    });
    if (!response.games) {
      return res.status(403).json({ error: "Biblioteca vacía o privada. Pon los detalles de juego en público en tu perfil de Steam." });
    }
    res.json(response.games.map((g) => ({ appid: g.appid, name: g.name, minutes: g.playtime_forever })));
  } catch (e) {
    res.status(502).json({ error: e.message });
  }
});

// Los juegos sin logros devuelven 400 "Requested app has no stats" en Steam: se tratan como 0 logros.
// Cualquier otro error se devuelve como error para que el cliente no lo guarde y pueda reintentar.
app.get("/api/achievements", async (req, res) => {
  const steamid = String(req.query.steamid || "");
  const appid = String(req.query.appid || "");
  if (!STEAMID.test(steamid)) return bad(res, "steamid no válido: deben ser 17 dígitos.");
  if (!APPID.test(appid)) return bad(res, "appid no válido.");
  try {
    const { playerstats } = await steam("ISteamUserStats/GetPlayerAchievements/v1", {
      steamid,
      appid,
    });
    const list = playerstats?.achievements || [];
    res.json({ total: list.length, achieved: list.filter((a) => a.achieved).length });
  } catch (e) {
    const detail = e.body?.playerstats?.error || "";
    if (e.status === 400 && /no stats/i.test(detail)) return res.json({ total: 0, achieved: 0 });
    if (e.status === 403) {
      return res.status(403).json({ error: "No puedo ver tus logros. Pon los detalles de juego en público en tu perfil de Steam." });
    }
    res.status(502).json({ error: detail ? `${e.message}: ${detail}` : e.message });
  }
});

// --- Tienda de Steam: caché en disco y ritmo controlado ---
// El límite de la tienda ronda las 200 peticiones cada 5 minutos, así que todas pasan por una cola con
// 1,6 s entre peticiones y, si Steam responde 429, se pausa todo (5 min por defecto) en lugar de insistir.
const CACHE_FILE = "cache.json";
const cache = (() => {
  try { return JSON.parse(readFileSync(CACHE_FILE, "utf8")); } catch { return {}; }
})();
cache.store ??= {};
cache.tags ??= {};
const saveCache = () => {
  try { writeFileSync(CACHE_FILE, JSON.stringify(cache)); } catch { /* no es crítico */ }
};

const GAP = 1600;
let nextSlot = 0, blockedUntil = 0, queue = Promise.resolve();
const storeFetch = (url, opts) => {
  const run = async () => {
    const blocked = blockedUntil - Date.now();
    if (blocked > 0) throw Object.assign(new Error("Steam ha limitado las peticiones"), { retryAfter: Math.ceil(blocked / 1000) });
    const wait = nextSlot - Date.now();
    if (wait > 0) await new Promise((r) => setTimeout(r, wait));
    nextSlot = Date.now() + GAP;
    const r = await fetch(url, opts);
    if (r.status === 429) {
      const secs = Number(r.headers.get("retry-after")) || 300;
      blockedUntil = Date.now() + secs * 1000;
      throw Object.assign(new Error("Steam ha limitado las peticiones"), { retryAfter: secs });
    }
    return r;
  };
  const p = queue.then(run);
  queue = p.catch(() => {});
  return p;
};
const fail = (res, e) => res.status(e.retryAfter ? 429 : 502).json({ error: e.message, retryAfter: e.retryAfter });

// Sugerencia de "juego sin final" a partir de las categorías de la tienda (no requiere clave).
// IDs de Steam: categoría 20 = MMO, 1 = multijugador, 2 = un jugador, 36 = PvP online, 49 = PvP; género 29 = multijugador masivo.
app.get("/api/storeinfo", async (req, res) => {
  const appid = String(req.query.appid || "").replace(/\D/g, "");
  if (!appid) return res.status(400).json({ error: "Falta appid" });
  if (cache.store[appid]) return res.json(cache.store[appid]);
  try {
    const r = await storeFetch(`https://store.steampowered.com/api/appdetails?appids=${appid}&l=english`);
    if (!r.ok) throw new Error(`La tienda respondió ${r.status}`);
    const body = await r.json().catch(() => { throw new Error("Respuesta inesperada de la tienda"); });
    const entry = body[appid];
    let out = { known: false };
    if (entry?.success) {
      const cats = new Set((entry.data.categories || []).map((c) => Number(c.id)));
      const genres = new Set((entry.data.genres || []).map((g) => Number(g.id)));
      const mmo = cats.has(20) || genres.has(29);
      const onlineOnly = !cats.has(2) && (cats.has(1) || cats.has(36) || cats.has(49));
      out = { known: true, endless: mmo || onlineOnly, reason: mmo ? "MMO" : onlineOnly ? "solo multijugador" : "" };
    }
    cache.store[appid] = out;
    saveCache();
    res.json(out);
  } catch (e) {
    fail(res, e);
  }
});

// Etiquetas de usuario de Steam (las que se ven en la tienda). No encontré una API oficial documentada,
// así que se leen de la página del juego: si Steam cambia esa página, hay que ajustar este bloque.
const decode = (s) => s.replace(/&amp;/g, "&").replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&lt;/g, "<").replace(/&gt;/g, ">");
app.get("/api/tags", async (req, res) => {
  const appid = String(req.query.appid || "").replace(/\D/g, "");
  if (!appid) return res.status(400).json({ error: "Falta appid" });
  if (cache.tags[appid]) return res.json({ tags: cache.tags[appid] });
  try {
    const r = await storeFetch(`https://store.steampowered.com/app/${appid}/?l=english`, {
      headers: { Cookie: "birthtime=631152001; lastagecheckage=1-0-1990; wants_mature_content=1" },
    });
    if (!r.ok) throw new Error(`La tienda respondió ${r.status}`);
    const html = await r.text();
    let tags = [];
    const modal = html.match(/InitAppTagModal\(\s*\d+,\s*(\[[^\]]*\])/);
    if (modal) {
      try { tags = JSON.parse(modal[1]).map((t) => t.name); } catch { /* se prueba el otro método */ }
    }
    if (!tags.length) {
      tags = [...html.matchAll(/class="app_tag"[^>]*>\s*([^<]+?)\s*</g)].map((m) => decode(m[1])).filter((t) => t !== "+");
    }
    tags = tags.slice(0, 10);
    if (tags.length) { // una lista vacía no se guarda: puede ser un fallo de lectura y así se podrá reintentar
      cache.tags[appid] = tags;
      saveCache();
    }
    res.json({ tags });
  } catch (e) {
    fail(res, e);
  }
});

// Solo en local por defecto: el servidor usa tu clave de Steam, así que no conviene exponerlo a la red.
const port = process.env.PORT || 3000;
const host = process.env.HOST || "127.0.0.1";
app.listen(port, host, () => console.log(`Steam Backlog en http://${host === "0.0.0.0" ? "localhost" : host}:${port}`));

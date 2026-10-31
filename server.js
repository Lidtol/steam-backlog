import express from "express";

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
  if (!res.ok) throw Object.assign(new Error(`Steam respondió ${res.status}`), { status: res.status });
  return res.json();
};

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
  try {
    const { response } = await steam("IPlayerService/GetOwnedGames/v1", {
      steamid: req.query.steamid,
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

// Los juegos sin logros devuelven error en Steam: se tratan como 0 logros.
app.get("/api/achievements", async (req, res) => {
  try {
    const { playerstats } = await steam("ISteamUserStats/GetPlayerAchievements/v1", {
      steamid: req.query.steamid,
      appid: req.query.appid,
    });
    const list = playerstats?.achievements || [];
    res.json({ total: list.length, achieved: list.filter((a) => a.achieved).length });
  } catch {
    res.json({ total: 0, achieved: 0 });
  }
});

const port = process.env.PORT || 3000;
app.listen(port, () => console.log(`Steam Backlog en http://localhost:${port}`));

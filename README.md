# Steam Backlog

Carga tu biblioteca de Steam y mira de un vistazo cuántos juegos tienes, cuántos te has pasado y cuántos siguen sin tocar.

## Cómo funciona

- Un pequeño servidor Express habla con la API web de Steam (la clave nunca llega al navegador).
- Introduces tu SteamID64, la URL de tu perfil o tu nombre de usuario.
- Cada juego tiene un estado: **sin tocar**, **pendiente**, **jugando**, **pasado** o **abandonado**.
- Si no has elegido estado, se deduce: 0 horas → sin tocar; 100 % de logros → pasado; el resto → pendiente.
- Tus estados se guardan en el `localStorage` del navegador.

## Requisitos

- Node.js 20.6 o superior
- Una [clave de API de Steam](https://steamcommunity.com/dev/apikey)
- Perfil de Steam con **detalles de juego en público**

## Puesta en marcha

```bash
npm install
cp .env.example .env   # y pega tu STEAM_API_KEY
npm start
```

Abre http://localhost:3000.

## Ideas pendientes

- Inicio de sesión con Steam (OpenID) en vez de pegar el ID
- Guardar estados en servidor en lugar de `localStorage`
- Duración estimada de cada juego para priorizar qué jugar a continuación
- Ordenar por "el siguiente que debería jugar"
- Despliegue (Render, Fly.io, Railway)

## Licencia

MIT

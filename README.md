# Steam Backlog

Carga tu biblioteca de Steam y mira de un vistazo cuántos juegos tienes, cuántos te has pasado y cuántos siguen sin tocar. Además te ayuda a elegir el siguiente y te recomienda juegos nuevos.

## Cómo funciona

- **Backend:** Spring Boot (Java 21). Habla con la API web de Steam (la clave nunca llega al navegador) y guarda los datos en **MySQL**. El esquema lo gestiona **Flyway**.
- **Frontend:** Angular.
- **Inicias sesión con Steam** (OpenID: inicias sesión en la propia web de Steam, la app nunca ve tu contraseña). Al entrar se carga tu biblioteca.
- También puedes ver la biblioteca pública de cualquiera (SteamID64, URL de perfil o nombre de usuario), pero en **modo lectura**: solo puedes cambiar estados y pedir recomendaciones de la tuya.
- Cada juego tiene un estado: **sin tocar**, **pendiente**, **jugando**, **pasado**, **abandonado** o **sin final**. Si no eliges ninguno, se deduce: 0 horas → sin tocar; 100 % de logros → pasado; el resto → pendiente.
- Cada juego muestra **cuándo lo jugaste por última vez** (`rtime_last_played`) y su **duración estimada**. Si un juego lleva más de 6 meses en «jugando» sin abrirlo, la app te pregunta si lo has abandonado.
- **Estadísticas:** cómo evoluciona tu backlog (se guarda una foto al día), horas por etiqueta y juegos por año de última partida.
- Los estados, las respuestas a los duelos, las bibliotecas cargadas y el historial se guardan en MySQL. El navegador guarda una copia en `localStorage` para arrancar al instante y no perder cambios si el servidor no responde (se suben en la siguiente sincronización).

## Recomendaciones

### «¿Qué juego me apetece pasarme ahora?»
Recomendación por contenido sobre tu propio backlog (`GET /api/recommendations/backlog`):

1. Cada juego es un vector **TF-IDF** de sus etiquetas de Steam. Las etiquetas que tiene casi todo (Indie, Singleplayer) valen casi 0.
2. Tu perfil es la suma de lo que has jugado, ponderada por `log(1 + horas)`: más si lo has pasado y en negativo si lo abandonaste. Lo que no abres desde hace tiempo pesa menos (la mitad cada 6 meses, hasta un mínimo de la mitad): tus gustos cambian.
3. Puntuación = afinidad (coseno con tu perfil) + preferencias aprendidas de tus duelos (regresión logística tipo **Bradley-Terry**) + calidad (límite inferior de **Wilson** de las reseñas) + empujón a lo que estás jugando y a lo que has abierto hace poco + un poco de azar. Si marcas «Prioriza los que te quedan poco por acabar», también cuenta lo que te falta según la duración estimada.
4. **MMR** para que los primeros no sean todos casi iguales.
5. Los 16 mejores se ordenan con duelos de dos en dos.

### «¿Qué juegos me recomiendas?»
Filtrado colaborativo basado en usuarios (`GET /api/recommendations/similar`):

1. Se compara tu biblioteca con la de tus **amigos de Steam** y la de los demás perfiles cargados en la app (vector de `log(1 + horas)` por juego, coseno con penalización si hay pocos juegos en común).
2. Con los 20 perfiles más parecidos se puntúan los juegos que **no tienes**: pesan más los vecinos muy parecidos y los juegos a los que les han echado más horas.

### Duración estimada
Steam no dice cuánto dura un juego y HowLongToBeat no tiene API pública, así que se estima con los perfiles guardados (`GET /api/durations`):

1. Si al menos 2 perfiles lo han marcado como **pasado**, la mediana de sus horas.
2. Si no, y al menos 3 perfiles le han echado más de una hora, la mediana de sus horas (marcada con «≈»: es solo una aproximación).

## API y seguridad

- Documentación interactiva en **http://localhost:3000/swagger-ui.html** (OpenAPI en `/v3/api-docs`).
- Lo público de Steam (bibliotecas, logros, etiquetas, duraciones) no pide sesión. Estados, duelos, recomendaciones y estadísticas exigen haber iniciado sesión y **siempre usan el SteamID de la sesión**, nunca uno que venga en la petición.
- La sesión va en una cookie `HttpOnly` y `SameSite=Lax`. Las peticiones que cambian datos llevan además un **token CSRF** (cookie `XSRF-TOKEN` → cabecera `X-XSRF-TOKEN`, que Angular añade solo).
- El inicio de sesión lleva un valor aleatorio (`state`) guardado en la sesión, para que nadie pueda colarte su cuenta con un enlace, y el identificador de sesión cambia al iniciarla.

## Estructura del backend

```
controller/   endpoints REST (validan y llaman a los servicios)
service/      lógica: bibliotecas, estados, recomendaciones, duraciones, estadísticas
repository/   Spring Data JPA        model/  entidades        dto/  lo que entra y sale por la API
steam/        Steam real o falso     auth/   inicio de sesión con Steam (OpenID)
recommend/    algoritmos de recomendación, sin Spring
config/       seguridad y OpenAPI    exception/  errores de la API
resources/db/migration/   migraciones de Flyway (V1, V2...)
```

Para cambiar el esquema, añade un `V5__lo_que_sea.sql` en `db/migration`: nunca edites una migración ya aplicada. Una base de datos creada antes de usar Flyway se marca como versión 1 sin tocarla y recibe el resto de migraciones.

## Requisitos

- Java 21 y Node.js 20.6 o superior
- MySQL 8 (no hace falta en modo offline)
- Docker, solo para los tests contra MySQL (`MySqlIntegrationTests`, con Testcontainers). Sin Docker se saltan; en GitHub Actions se ejecutan siempre.
- Una [clave de API de Steam](https://steamcommunity.com/dev/apikey)
- Perfil de Steam con **detalles de juego en público** (y la lista de amigos pública para las recomendaciones de perfiles parecidos)

## Puesta en marcha

Crea la base de datos y el usuario (una sola vez; las tablas las crea la aplicación):

```bash
sudo systemctl start mysql
sudo mysql -e "CREATE DATABASE IF NOT EXISTS steam_backlog;
  CREATE USER IF NOT EXISTS 'steam'@'localhost' IDENTIFIED BY 'steam';
  GRANT ALL ON steam_backlog.* TO 'steam'@'localhost';"
```

Después:

```bash
cp .env.example .env   # pega tu STEAM_API_KEY (y DB_URL / DB_USER / DB_PASSWORD si no usas los de arriba)
./dev.sh               # en Windows: .\dev.ps1
```

Abre http://localhost:4200.

### Modo offline

`./dev.sh --offline` usa un Steam falso (`backend/src/main/resources/fake-steam`) y una base de datos H2 en memoria: no hace falta ni clave, ni red, ni MySQL. «Iniciar sesión con Steam» abre una página para elegir una cuenta de prueba. Cuentas de prueba: `meowtester`, `soulsenjoyer`, `coopsquad`, `pixelrogue`, `cozycorner`, `metroidmaker`, `privado`, `nuevo`.

## Ideas pendientes

- Despliegue (Render, Fly.io, Railway). Detrás de un proxy, define `PUBLIC_URL` para que Steam vuelva a la dirección correcta.
- Guardar las sesiones en la base de datos (Spring Session) para no perderlas al reiniciar el servidor

## Licencia

MIT

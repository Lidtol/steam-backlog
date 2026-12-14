# Steam Backlog

Carga tu biblioteca de Steam y mira de un vistazo cuántos juegos tienes, cuántos te has pasado y cuántos siguen sin tocar. Además te ayuda a elegir el siguiente y te recomienda juegos nuevos.

## Cómo funciona

- **Backend:** Spring Boot (Java 21). Habla con la API web de Steam (la clave nunca llega al navegador) y guarda los datos en **MySQL**. El esquema lo gestiona **Flyway**.
- **Frontend:** Angular.
- **Inicias sesión con Steam** (OpenID: inicias sesión en la propia web de Steam, la app nunca ve tu contraseña). Al entrar se carga tu biblioteca.
- También puedes ver la biblioteca pública de cualquiera (SteamID64, URL de perfil o nombre de usuario), pero en **modo lectura**: solo puedes cambiar estados y pedir recomendaciones de la tuya.
- En las recomendaciones puedes decir **«Me gusta»** o **«No me interesa»** (`PUT /api/feedback`). Las dos opiniones entran en tu perfil de gustos con el peso de unas 10 h jugadas (suman o restan las etiquetas del juego), así que suben o bajan los juegos parecidos en los dos recomendadores. Lo que no te interesa deja de recomendarse.
- Cada juego tiene un estado: **sin tocar**, **pendiente**, **jugando**, **pasado**, **abandonado** o **sin final**. Si no eliges ninguno, se deduce: 0 horas → sin tocar; 100 % de logros → pasado; el resto → pendiente.
- Cada juego muestra **cuándo lo jugaste por última vez** (`rtime_last_played`) y su **duración estimada**. Si un juego lleva más de 6 meses en «jugando» sin abrirlo, la app te pregunta si lo has abandonado.
- **Estadísticas:** cómo evoluciona tu backlog (se guarda una foto al día), tu **perfil de gustos** (las 8 etiquetas que más pesan para el recomendador), horas por etiqueta y juegos por año de última partida. También **retos del mes** («pasar 3 juegos», «jugar 20 horas», «reducir el backlog en 5»): el progreso se calcula comparando la foto de hoy con la de antes de empezar el mes.
- Los estados, las respuestas a los duelos, las bibliotecas cargadas y el historial se guardan en MySQL. El navegador guarda una copia en `localStorage` para arrancar al instante y no perder cambios si el servidor no responde (se suben en la siguiente sincronización).
- Los datos de la tienda (etiquetas, reseñas, tipo) y los logros se van rellenando **en segundo plano** después de cargar una biblioteca, empezando por tus juegos. Se guardan en un catálogo compartido en la base de datos, así que cada juego se pide a Steam una sola vez.

## Arquitectura

```
Navegador (Angular)  ──/api──▶  Spring Boot  ──▶  API web y tienda de Steam (o el Steam falso en modo offline)
                                    │
                                    ▼
                              MySQL (H2 en modo offline y en los tests), esquema con Flyway
```

- **Backend** en capas: los controladores validan la petición (Bean Validation) y llaman a los servicios, los servicios tienen la lógica y los repositorios de Spring Data JPA hablan con la base de datos. Los algoritmos de recomendación están en `recommend/` como código puro, sin Spring, para poder probarlos solos. Steam se usa a través de la interfaz `SteamSource`, que es la real o la falsa según el perfil (`offline`).
- **Frontend**: Angular con componentes *standalone* y *signals*. Hay una ruta por pantalla (`/biblioteca`, `/que-jugar`, `/descubrir`, `/comparar`, `/estadisticas`). Un *guard* protege las que piden sesión. Un interceptor recoge todos los errores de la API en un solo sitio: si la sesión caduca (401) vuelve a la portada, y si te pasas del límite (429) te dice cuánto esperar. El estado de la biblioteca está en servicios (`Backlog`, `LibraryStore`, `SyncService`, `EnrichmentWatcher`, `Snapshots`), no en los componentes.
- **Desarrollo**: `ng serve` en el puerto 4200 redirige `/api` al backend del 3000. **Producción**: Spring Boot sirve también el Angular compilado, así que web y API van por el mismo origen y la cookie de sesión no necesita CORS.

## Recomendaciones

### En resumen

| Técnica | Para qué | Dónde |
|---|---|---|
| **TF-IDF** | Cada juego es un vector de sus etiquetas; las que tiene casi todo (Indie) pesan poco | `TfIdf`, `TasteProfile` |
| **Bradley-Terry** (regresión logística) | Aprender qué te apetece de tus respuestas a los duelos | `BacklogScorer` |
| **Límite inferior de Wilson** | Calidad según las reseñas sin fiarse de porcentajes con pocas reseñas | `BacklogScorer.wilson` |
| **MMR** (*Maximal Marginal Relevance*) | Que la lista no sean diez juegos casi iguales | `Mmr` |
| **Filtrado colaborativo con *shrinkage*** | Recomendar lo que juegan perfiles parecidos al tuyo, sin fiarse de los que tienen pocos juegos en común: parecido × `comunes / (comunes + 3)` | `SimilarScorer` |
| **Híbrido** | Mezclar el colaborativo con uno por contenido según cuántos vecinos tienes | `HybridScorer`, `ContentScorer` |

Cómo se mide que el recomendador acierta: [Cómo sé que funciona](#cómo-sé-que-funciona). Cómo se publica la web: [Despliegue](#despliegue).

### «¿Qué juego me apetece pasarme ahora?»
Recomendación por contenido sobre tu propio backlog (`GET /api/recommendations/backlog`):

1. Cada juego es un vector **TF-IDF** de sus etiquetas de Steam. Las etiquetas que tiene casi todo (Indie, Singleplayer) valen casi 0.
2. Tu perfil es la suma de lo que has jugado, ponderada por `log(1 + horas)`: más si lo has pasado y en negativo si lo abandonaste. Lo que no abres desde hace tiempo pesa menos (la mitad cada 6 meses, hasta un mínimo de la mitad): tus gustos cambian.
3. Puntuación = afinidad (coseno con tu perfil) + preferencias aprendidas de tus duelos (regresión logística tipo **Bradley-Terry**) + calidad (límite inferior de **Wilson** de las reseñas) + empujón a lo que estás jugando y a lo que has abierto hace poco + un poco de azar. Si marcas «Prioriza los que te quedan poco por acabar», también cuenta lo que te falta según la duración estimada. Y si eliges cuánto tiempo tienes (una tarde, un fin de semana o una semana; parámetro `hours`), solo entran los juegos a los que les queda como mucho eso. Los de duración desconocida entran siempre.
4. **MMR** para que los primeros no sean todos casi iguales.
5. Los 16 mejores se ordenan con duelos de dos en dos. Las respuestas se guardan, y el botón «Reiniciar duelos» (`DELETE /api/duels`) las olvida cuando lo que elegiste hace tiempo ya no es lo que te apetece ahora.

Con la sesión iniciada, la portada enseña directamente el primero de esa lista, con su porqué y lo que dura. «Otro» pasa al siguiente, «Hoy no me apetece» lo quita hasta mañana (se guarda en el navegador) y «Elegir con duelos» lleva al torneo.

Si no te apetecen los duelos, la **ruleta** del selector elige al azar entre los 5 primeros de esa lista. Con `prefers-reduced-motion` va directa al resultado, sin animación.

### «¿Qué juegos me recomiendas?»
Un recomendador **híbrido** (`GET /api/recommendations/similar`): junta el filtrado colaborativo con uno por contenido. El colaborativo acierta más cuando tiene con quién compararte, pero sin amigos públicos ni perfiles parecidos no devuelve nada (el *arranque en frío*); el de contenido siempre tiene algo que decir.

**Colaborativo** (`SimilarScorer`), filtrado basado en usuarios:

1. Se compara tu biblioteca con la de tus **amigos de Steam** y la de los demás perfiles cargados en la app que han jugado **al menos 2 de tus juegos** (`app.similar.min-common-games`). Ese filtro lo hace la base de datos con un índice, así que no se cargan todas las bibliotecas en cada consulta.
2. Cada perfil es un vector de `log(1 + horas) × IDF` por juego, con IDF = `ln(perfiles / perfiles que lo tienen)`: compartir Counter-Strike no dice nada de dos personas; compartir Hollow Knight, sí. El parecido es el coseno multiplicado por `comunes / (comunes + 3)` (*shrinkage*): dos perfiles con un solo juego en común pueden salir idénticos por casualidad, así que con pocos juegos compartidos el parecido se encoge hacia 0.
3. Si un vecino usa la app y ha marcado un juego, **abandonado** cuenta como no jugado y **pasado** vale ×1,5.
4. Con los 20 perfiles más parecidos se puntúan los juegos que **no tienes**: pesan más los vecinos muy parecidos y los juegos a los que les han echado más horas, y menos (otra vez el IDF) los que tiene todo el mundo. Fuera lo que la tienda dice que no es un juego (demos, DLC, bandas sonoras...).

**Por contenido** (`ContentScorer`):

1. Candidatos: juegos del catálogo guardado en la base de datos que no tienes, con `type=game` y al menos **500 reseñas** (`app.content.min-reviews`), para no recomendar cosas que no conoce nadie. La base de datos ya filtra los que comparten alguna etiqueta con lo que juegas.
2. Tu perfil es **el mismo que el del backlog** (`TasteProfile`): la suma de lo que has jugado pesada por horas, estado y cuándo lo jugaste.
3. Puntuación = coseno entre tu perfil y las etiquetas (TF-IDF) del juego.

**La mezcla** (`HybridScorer`):

1. Cada lista se **normaliza** dividiendo por su mejor puntuación: el colaborativo suma horas × IDF y el de contenido es un coseno, así que sus escalas no se parecen.
2. Peso del colaborativo = `vecinos / (vecinos + 5)` (`app.hybrid.k`); el resto, para el contenido. Es la misma idea que la penalización del parecido entre perfiles: con pocos datos no te fías del todo. Sin vecinos manda solo el contenido; con 5, mitad y mitad; con 20, 0,8 para el colaborativo. Un juego que sale en las dos listas suma las dos partes.
3. **MMR** sobre la mezcla para que la lista sea variada.
4. Cada recomendación dice **de dónde sale** («Perfiles parecidos» o «Por lo que juegas», según la parte que más aporta), a qué juegos tuyos se parece («Porque se parece a Hades y Dead Cells»: los dos con más `log(1 + horas) × parecido de etiquetas`) y, si sale por contenido, qué etiquetas tuyas encajan.

### «Parecidos a este»
En tu biblioteca, cada fila tiene un botón «Parecidos» (`GET /api/recommendations/like?appid=…`). Busca en tu backlog (sin tocar, pendientes y en curso) los juegos con el vector **TF-IDF** de etiquetas más cercano al del juego elegido, con los mismos vectores que el recomendador del backlog. Enseña cuánto se parecen (coseno) y las etiquetas en común que más pesan. Lo normal es partir de uno que te has pasado y te gustó.

### Duración estimada
Steam no dice cuánto dura un juego y HowLongToBeat no tiene API pública, así que se estima con los perfiles guardados (`GET /api/durations`):

1. Si al menos 2 perfiles lo han marcado como **pasado**, la mediana de sus horas.
2. Si no, y al menos 3 perfiles le han echado más de una hora, la mediana de sus horas (marcada con «≈»: es solo una aproximación).

### Comparar con un amigo
En `/comparar` (`GET /api/recommendations/compare?steamid=…`) escribes otro perfil público y ves:

1. **Compatibilidad** (0 a 100 %): el mismo parecido entre perfiles del colaborativo (coseno de `log(1 + horas) × IDF` con el encogimiento por pocos juegos en común). El IDF va suavizado, `ln(1 + perfiles / perfiles que lo tienen)`, porque con pocos perfiles guardados el normal vale 0 justo para lo que tenéis en común.
2. **Juegos en común**, de más a menos horas de los dos.
3. **Juegos suyos que te encajarían**: los que ha jugado y tú no tienes, por afinidad de etiquetas con tu perfil de gustos (`TasteProfile`). Los que aún no tienen etiquetas se piden a la tienda y, mientras, salen por sus horas.

## Cómo sé que funciona

«¿Qué juegos me recomiendas?» se mide con una evaluación offline *hold-out* (`RecommenderEvaluationTest`). Se compara el híbrido con el colaborativo solo (`SimilarScorer`) y con un baseline:

1. A cada perfil con al menos 5 juegos jugados se le **quitan de la biblioteca** sus juegos más jugados: el 20 %, entre 1 y 5. Son lo que sabemos seguro que le gusta. (Si solo se quitaran de los resultados, el recomendador los descartaría por «ya lo tienes» y siempre saldría 0).
2. Se le piden 10 recomendaciones comparándolo con los demás perfiles (con el mismo filtro de 2 juegos en común que el servidor).
3. **Hit@10**: ¿sale al menos uno de los ocultos? **Recall@10**: ¿qué parte de los ocultos sale? Se hace la media de todos los perfiles.
4. Se compara con un baseline **«más populares»**: los juegos que tienen más perfiles, quitando los tuyos. Si el recomendador no le gana, no aporta nada.

Todo es determinista: los recomendadores no usan azar y los perfiles generados salen de una semilla fija (2026). Si cambian las cifras es porque ha cambiado el algoritmo o los datos. El test **falla si el híbrido queda por debajo del baseline o del colaborativo solo** en el tercer conjunto, y si no mejora al colaborativo con los perfiles de pocos vecinos.

| Conjunto | Perfiles evaluados | Recomendador | Hit@10 | Recall@10 |
|---|---:|---|---:|---:|
| Steam falso (perfiles a mano) | 6 | Híbrido | **1,000** | **0,778** |
| | | SimilarScorer | 0,667 | 0,500 |
| | | Más populares | 0,667 | 0,472 |
| Perfiles a mano, con 60 generados como vecinos | 6 | Híbrido | **1,000** | **0,833** |
| | | SimilarScorer | **1,000** | **0,833** |
| | | Más populares | 0,667 | 0,389 |
| Perfiles a mano + 60 generados | 59 | Híbrido | **0,966** | **0,927** |
| | | SimilarScorer | 0,932 | 0,893 |
| | | Más populares | 0,441 | 0,291 |
| Con menos de 5 vecinos (a mano + 12 generados) | 8 | Híbrido | **1,000** | **0,875** |
| | | SimilarScorer | 0,875 | 0,750 |
| | | Más populares | 0,250 | 0,104 |

Cómo leerlo:

- Con solo los 6 perfiles a mano, cada perfil tiene 5 vecinos: el **colaborativo solo** (SimilarScorer) **empata** con el baseline en Hit y gana por poco en Recall; el híbrido, gracias al respaldo por contenido, sí le gana en las dos. Con tan pocos, cada perfil mueve la cifra un 17 %, así que no demuestra nada ni a favor ni en contra.
- Los **perfiles generados** (`TasteProfiles`) parten de 6 grupos de gustos (roguelikes, souls, cozy, coop, metroidvania y RPG). Cada perfil juega muchas horas a la mayoría de los juegos de su grupo y además tiene ruido: a veces un segundo gusto, tres superventas que tiene casi todo el mundo (más probables cuantas más reseñas tienen) y un par de juegos comprados sin abrir. Unos 7 perfiles generados juegan menos de 5 juegos y no se evalúan.
- La fila del medio es la más honesta: los juegos ocultos los eligió una persona, no el generador, y los generados solo sirven de vecinos.

Limitaciones:

- **El dataset es pequeño y sintético.** 57 juegos en el catálogo y 66 perfiles: en Steam de verdad hay decenas de miles de juegos y una cola larga que aquí no existe.
- **Los perfiles generados favorecen al recomendador.** Dan por hecho que la gente se agrupa por gustos, que es justo lo que aprovecha el filtrado colaborativo. El ruido lo suaviza, pero la diferencia de la última fila (0,89 frente a 0,29) es más un techo que una promesa.
- Ocultar los más jugados mide si el recomendador encuentra **lo que más te gusta**, no si descubre algo nuevo o variado (el MMR, que varía la lista, aquí puede restar).
- No se evalúan los juegos abandonados: el evaluador solo ve horas (y, para el de contenido, las etiquetas del catálogo falso).

Qué aportó cada cambio del colaborativo (P1-4), medido así (Hit@10 / Recall@10):

| Cambio | A mano | A mano con vecinos generados | Todos |
|---|---:|---:|---:|
| Antes | 0,667 / 0,417 | 1,000 / 0,778 | 0,915 / 0,879 |
| IDF solo en la puntuación | 0,667 / 0,417 | 1,000 / 0,833 | 0,915 / 0,867 |
| IDF solo en el parecido | 0,667 / 0,500 | 1,000 / 0,833 | 0,915 / 0,884 |
| **IDF en los dos** (el elegido) | 0,667 / 0,500 | 1,000 / 0,833 | 0,932 / 0,884 |
| + solo juegos (`type=game`) y estados de los vecinos | igual | igual | igual |
| + filtro de 2 juegos en común | 0,667 / 0,500 | 1,000 / 0,833 | 0,932 / **0,893** |

Los dos cambios que quedan «igual» no se pueden medir aquí (el catálogo falso solo tiene juegos y el evaluador no ve estados); se prueban en `ScorerTests` y `RecommendationTests`. Con un filtro de 3 juegos en común baja a 0,881 / 0,828 y con 4, a 0,712 / 0,638: deja fuera vecinos buenos.

Qué aporta el híbrido (P1-5) según cuántos perfiles hay. Con pocos perfiles hay pocos vecinos, que es como está la base de datos cuando la app empieza a usarse:

| Perfiles generados | Evaluados | Híbrido | SimilarScorer | Con < 5 vecinos | Híbrido | SimilarScorer |
|---:|---:|---:|---:|---:|---:|---:|
| 0 | 6 | **1,000 / 0,778** | 0,667 / 0,500 | 6 | **1,000 / 0,778** | 0,667 / 0,500 |
| 6 | 12 | **1,000 / 0,861** | 0,833 / 0,736 | 8 | **1,000 / 0,833** | 0,875 / 0,771 |
| 12 | 16 | **1,000 / 0,896** | 0,938 / 0,854 | 8 | **1,000 / 0,875** | 0,875 / 0,750 |
| 18 | 21 | **0,952 / 0,802** | 0,857 / 0,730 | 3 | 1,000 / 0,667 | 1,000 / 0,667 |
| 30 | 32 | **0,906 / 0,760** | 0,813 / 0,714 | 2 | **0,500 / 0,500** | 0,000 / 0,000 |
| 60 | 59 | **0,966 / 0,927** | 0,932 / 0,893 | 1 | 0,000 / 0,000 | 0,000 / 0,000 |

En ninguna fila empeora, y la mejora es mayor cuanto menos perfiles hay. Con 60 generados casi nadie tiene menos de 5 vecinos (1 perfil), por eso la prueba de «pocos vecinos» se hace con 12.

Y según la K de la mezcla (Hit@10 / Recall@10 del híbrido). Con K = 1 el colaborativo manda casi siempre y se pierde lo que aporta el contenido; con 10 o más, el contenido pesa demasiado incluso con muchos vecinos. 3 y 5 empatan; se eligió 5 para que el contenido no desaparezca del todo con muchos vecinos (con 20, pesa 0,2):

| K | Steam falso | A mano con vecinos generados | Todos | Pocos vecinos (a mano + 12) |
|---:|---:|---:|---:|---:|
| 1 | 1,000 / 0,778 | 1,000 / 0,833 | 0,932 / 0,893 | 0,875 / 0,750 |
| 3 | 1,000 / 0,778 | 1,000 / 0,833 | 0,966 / 0,927 | 1,000 / 0,875 |
| **5** | 1,000 / 0,778 | 1,000 / 0,833 | 0,966 / 0,927 | 1,000 / 0,875 |
| 10 | 1,000 / 0,778 | 1,000 / 0,833 | 0,966 / 0,910 | 1,000 / 0,813 |
| 20 | 1,000 / 0,778 | 1,000 / 0,833 | 0,966 / 0,910 | 1,000 / 0,813 |

Ojo con lo que el híbrido tiene a favor aquí: el catálogo falso solo tiene 57 juegos, todos conocidos y con buenas etiquetas, así que para el de contenido es fácil acertar. En Steam de verdad la lista de candidatos es mucho más larga y las cifras serán más bajas.

## API y seguridad

- Documentación interactiva en **http://localhost:3000/swagger-ui.html** (OpenAPI en `/v3/api-docs`).
- Lo público de Steam (bibliotecas, logros, etiquetas, duraciones) no pide sesión. Estados, duelos, recomendaciones y estadísticas exigen haber iniciado sesión y **siempre usan el SteamID de la sesión**, nunca uno que venga en la petición.
- La sesión va en una cookie `HttpOnly` y `SameSite=Lax`. Las peticiones que cambian datos llevan además un **token CSRF** (cookie `XSRF-TOKEN` → cabecera `X-XSRF-TOKEN`, que Angular añade solo).
- El inicio de sesión lleva un valor aleatorio (`state`) guardado en la sesión, para que nadie pueda colarte su cuenta con un enlace, y el identificador de sesión cambia al iniciarla.
- Los parámetros se validan con anotaciones (`@SteamId`, `@AppId`, `@Valid`). Todos los errores salen con el mismo JSON y el mensaje en español: `{ "error": "...", "retryAfter": n, "correlationId": "..." }` (`retryAfter` solo cuando toca esperar).
- Los códigos de error los decide solo `ApiExceptionHandler`: los servicios lanzan excepciones de dominio (`NotFoundException`, `ConflictException`, `SteamUnavailableException`...) que no saben nada de HTTP.
- **Trazabilidad:** cada respuesta lleva la cabecera `X-Correlation-ID` (la del cliente si manda una válida, o una nueva). Va también en el JSON de error y en cada línea del log de esa petición, así que `grep <id>` saca todo lo que le pasó.
- **Límite de peticiones por IP** (cubo de fichas): 10 por minuto a las rutas que llaman a Steam y 120 por minuto al resto de la API. Al pasarse, responde `429` con la cabecera `Retry-After`. Sin esto, cualquiera podría gastar la cuota diaria de la clave de Steam pidiendo bibliotecas sin parar.

## Privacidad

- Desde la app puedes **borrar todos tus datos** (`DELETE /api/me`): se borra tu perfil y la base de datos borra en cascada tu biblioteca, estados, duelos, historial, retos y logros. Al cerrar sesión también se limpia la copia del navegador.
- Los perfiles de terceros (tus amigos o bibliotecas que alguien consultó) no han dado permiso, así que **caducan**: si nunca han iniciado sesión y nadie los consulta en 30 días (`app.retention.days`), se borran solos cada noche.

## Estructura del backend

```
controller/   endpoints REST (validan y llaman a los servicios)
service/      lógica: bibliotecas, estados, recomendaciones, duraciones, estadísticas
repository/   Spring Data JPA        model/  entidades        dto/  lo que entra y sale por la API
steam/        Steam real o falso     auth/   inicio de sesión con Steam (OpenID)
recommend/    algoritmos de recomendación, sin Spring
config/       seguridad, OpenAPI y límite de peticiones   exception/  errores de la API
validation/   anotaciones @SteamId y @AppId
resources/db/migration/   migraciones de Flyway (V1, V2...)
```

Para cambiar el esquema, crea una migración nueva con el número siguiente al último (`V<n>__lo_que_sea.sql`) en `db/migration`: nunca edites una migración ya aplicada, porque Flyway comprueba su checksum y la app no arrancaría. Una base de datos creada antes de usar Flyway se marca como versión 1 sin tocarla y recibe el resto de migraciones.

## Requisitos

- Java 21 y Node.js 22.22 o 24.15 o superior (lo que pide Angular 22; la CI usa Node 24)
- MySQL 8 (no hace falta en modo offline)
- Docker, solo para los tests contra MySQL (`MySqlIntegrationTests`, con Testcontainers). Sin Docker se saltan; en GitHub Actions se ejecutan siempre.
- Una [clave de API de Steam](https://steamcommunity.com/dev/apikey) (tampoco hace falta en modo offline)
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

`./dev.sh --offline` (en Windows: `.\dev.ps1 -Offline`) usa un Steam falso (`backend/src/main/resources/fake-steam`) y una base de datos H2 en memoria: no hace falta ni clave, ni red, ni MySQL. Al arrancar se carga en la base de datos todo el catálogo falso, como un servidor que ya lleva tiempo en marcha: así `nuevo`, que no tiene amigos ni vecinos, recibe recomendaciones por contenido. «Iniciar sesión con Steam» abre una página para elegir una cuenta de prueba. Cuentas de prueba: `meowtester`, `soulsenjoyer`, `coopsquad`, `pixelrogue`, `cozycorner`, `metroidmaker`, `privado`, `nuevo`.

Con `--build` (`-Build` en Windows) se compila el Angular y lo sirve el propio backend en http://127.0.0.1:3000, como en producción.

### Probar la API a mano

Con el backend en modo offline (`./dev.sh --offline`) hay dos formas:

- **Swagger UI** en http://localhost:3000/swagger-ui.html: cada operación con sus parámetros y sus códigos de error.
- **Colección Bruno** en [`bruno/`](bruno): ábrela en [Bruno](https://www.usebruno.com/) y elige el entorno `offline`, o ejecútala desde la terminal con `npm i -g @usebruno/cli` y `cd bruno && bru run --env offline`. Son 16 peticiones numeradas que hacen el recorrido completo: token CSRF, inicio de sesión con la cuenta de prueba `meowtester`, biblioteca, cambio de estado, duelo nuevo (201) y repetido (200), los rechazos (400, 403, 405, 415) y borrar los datos (204 y luego 401). Cada una lleva sus tests, y se puede repetir sin reiniciar el servidor, porque al final se borran los datos de la cuenta.

### Tests

```bash
cd backend && ./mvnw verify          # tests, cobertura de JaCoCo (target/site/jacoco) y .jar; en Windows: .\mvnw.cmd verify
cd frontend && npx ng test --watch=false
```

Los tests del backend usan el perfil `offline` y H2. Los de MySQL (`MySqlIntegrationTests`) se saltan si no hay Docker. La CI de GitHub Actions lo pasa todo (front, back y build) en cada push a una rama que no sea `main`.

## Despliegue

La app se sirve desde un ordenador propio con Docker, y un túnel de Cloudflare la saca a internet con HTTPS sin abrir puertos en el router.

- **`Dockerfile`**: compila el Angular con Node y el backend con Maven, y deja una imagen con solo el JRE y el `.jar`, con un usuario que no es root. Spring Boot sirve también el front, así que web y API van por el mismo origen.
- **`docker-compose.yml`**: la app y MySQL 8.4, con los datos en el volumen `mysql-data`. La app espera a que MySQL pase su healthcheck y Flyway migra al arrancar. MySQL no se publica, y la app solo escucha en `127.0.0.1:3000`.
- **Perfil `prod`** (`application-prod.properties`, lo activa la imagen):
  - Escucha en `0.0.0.0` dentro del contenedor y se fía de las cabeceras `X-Forwarded-*` del proxy, así el rate limit ve la IP real.
  - La cookie de sesión es `Secure` y la sesión dura 7 días.
  - Swagger está desactivado.
  - **`PUBLIC_URL` es obligatoria**: sin ella, o si no es `https://` (salvo `http://localhost`), la app no arranca. Así el inicio de sesión con Steam nunca sale de la cabecera `Host`, que la escribe el cliente.

### Probarlo en local

```bash
cp .env.docker.example .env.docker      # rellena DB_PASSWORD, MYSQL_ROOT_PASSWORD y STEAM_API_KEY
docker compose --env-file .env.docker up --build
```

Abre http://localhost:3000. Las variables van en `.env.docker` y no en `.env` porque ese lo lee también `./dev.sh`. Si estuvieran juntas, el inicio de sesión en desarrollo volvería a la dirección del despliegue.

### Publicarlo con un túnel de Cloudflare

1. Instala `cloudflared` (en Windows: `winget install --id Cloudflare.cloudflared`).
2. Abre el túnel y déjalo abierto: `cloudflared tunnel --url http://localhost:3000`. Escribe una dirección del tipo `https://palabras-al-azar.trycloudflare.com`.
3. Pon esa dirección en `PUBLIC_URL` dentro de `.env.docker` y arranca o reinicia la app con `docker compose --env-file .env.docker up -d --build`.
4. Entra en esa dirección e inicia sesión con Steam. En Steam no hay que registrar nada: el realm es la propia `PUBLIC_URL`.

El túnel rápido cambia de dirección cada vez que se abre, y entonces hay que repetir el paso 3. Para tener una dirección fija hace falta un dominio en Cloudflare y un túnel con nombre (`cloudflared tunnel create`).

Limitaciones: la web solo está disponible mientras el ordenador y el túnel estén encendidos. Además, las sesiones viven en memoria, así que al reiniciar la app hay que volver a iniciar sesión.

## Ideas pendientes

- Guardar las sesiones en la base de datos (Spring Session) para no perderlas al reiniciar el servidor

## Licencia

MIT

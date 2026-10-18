---
name: levantar-stack-parcial
description: Levanta solo lo necesario para probar una feature de punta a punta (gateway + un microservicio ya integrado a la plataforma, como users-service, + su base de datos), sin traer los otros ~11 microservicios del curso. Usar cuando alguien pregunta cómo probar su feature con el Gateway real (login, headers de identidad, JWT) sin levantar toda la plataforma, o menciona docker compose / tpi-system-compose / "probar end-to-end" / "levantar parcial".
---

# Levantar un stack parcial para probar una feature

## Cuándo usar esta skill

Usar esto cuando se necesita probar una feature **de punta a punta, con el
Gateway real delante** (porque el microservicio no valida JWT por su cuenta,
confía en los headers que el Gateway inyecta — ver `AGENTS.md` del micro en
cuestión), pero **sin levantar los ~12 microservicios de la cátedra**.

**No usar esta skill si:**

- La feature no necesita el Gateway (alcanza con `npm run dev` +
  `proxy.conf.json` apuntando directo al micro, con headers de identidad
  fijos — ver `PROXY.md` del front). Eso ya cubre la mayoría de los casos de
  "solo quiero ver mi pantalla".
- Se está integrando un microservicio **nuevo** a la plataforma por primera
  vez — para eso existe la skill `levantar-micro` /
  `integrate-micro-gateway` de `tpi-system-compose`, que resuelve el
  onboarding (registro en Eureka, allowlist del Gateway, etc.). Esta skill
  asume que el microservicio **ya está integrado** (como `users-service`,
  que viene hardcodeado en el `docker-compose.yml` base).

## Por qué existe esto

`tpi-system-compose` trae un `docker-compose.yml` base con el micro ya
registrado, pero **usando la imagen publicada** (`ghcr.io/...`), no el
código local. Para probar una rama propia hay que decirle a Compose que
construya ese servicio desde el checkout local en vez de bajar la imagen —
y no hay un archivo de ejemplo ya armado para eso, hay que crearlo (este es
precisamente el archivo `docker-compose.override.yml`, que **nunca se
commitea** — agregarlo al `.gitignore` del repo si todavía no está).

**Probado de punta a punta** (gateway + users-service + MySQL + Redis +
Eureka + Kafka, todo sano, con un endpoint real respondiendo a través del
Gateway) — esta skill ya no es teórica, estos son los pasos reales que
funcionaron.

## 🏷️ Regla de etiquetado: TODO archivo temporal lleva este header

Cualquier archivo que esta skill haga crear — `.env`, `docker-compose.override.yml`,
un script de sync, cambios a `proxy.conf.json`, lo que sea — es **local y
transitorio**. Para que nunca se confunda con algo real ni termine en un
commit por accidente, **todo archivo nuevo que no sea código de la feature
lleva, como primera línea, este header**:

```
# ⚠️ TEMPORAL — SOLO para este stack local. NUNCA commitear ni pushear este archivo.
```

(en YAML/`.env`/shell, `#`; en JSON no se puede poner un comentario real —
para `proxy.conf.json`, que sí es un archivo versionado que se edita
temporalmente en vez de crearse, usar el campo `"_tema"` que ya tiene cada
entrada para dejar la misma advertencia en texto, como ya se hace en el
paso 4).

Esto es una capa extra de seguridad, no un reemplazo de las otras dos reglas
que ya exige esta skill:

1. Los archivos _nuevos_ (scripts, etc.) viven **fuera del repo** (scratchpad
   u otra carpeta), nunca adentro — el header es para el caso en que alguien
   igual los cree adentro por apuro.
2. Los archivos _versionados_ que se tocan temporalmente (`proxy.conf.json`)
   se **revierten** antes de cualquier commit (`git checkout -- archivo`) —
   el header en `_tema` es para que, si alguien se olvida de revertir, el
   `git diff` sea imposible de pasar por alto en el chequeo obligatorio de
   más abajo.

## Prerrequisitos

- Docker Desktop corriendo.
- `tpi-system-compose` clonado como carpeta **hermana** del/los repos de la
  feature (misma carpeta padre).
- El repo del microservicio en la rama que se quiere probar, con su jar ya
  compilado (`./mvnw -DskipTests package` — el `Dockerfile` solo copia
  `target/*.jar`, no compila nada adentro).

### Login a GHCR (si el Gateway usa imagen publicada)

Si `GATEWAY_IMAGE` (o cualquier otra imagen) apunta a `ghcr.io/...`, hace
falta autenticarse una vez:

1. En GitHub: foto de perfil → **Settings** → **Developer settings** (al
   fondo del menú izquierdo) → **Personal access tokens** → **Tokens
   (classic)** → **Generate new token (classic)**.
2. Nombre descriptivo, expiración la que se prefiera, y tildar **solo**
   el scope `read:packages`.
3. **Generate token** — copiarlo ahora, GitHub lo muestra una única vez.
4. En una terminal:
   ```bash
   docker login ghcr.io -u TU_USUARIO_DE_GITHUB
   ```
   Como contraseña, pegar el token (no la contraseña real de GitHub). Tiene
   que decir `Login Succeeded`.

## Paso 1 — `.env` de `tpi-system-compose`

Copiar `.env.example` a `.env` (gitignorado, uno por persona) y completar
**todas** las variables que tengan `${VAR:?...}` en el `docker-compose.yml`
base, no solo las de los servicios que se van a levantar — Compose valida
(interpola) el archivo completo antes de arrancar nada, así que si falta,
por ejemplo, `WEBAPP_IMAGE` porque "total no vamos a levantar `webapp`", el
comando entero falla antes de tocar un contenedor. Completar esas igual con
cualquier valor del `.env.example` (no hace falta que sea correcto, nunca se
usa si no se levanta ese servicio).

```
# ⚠️ TEMPORAL — SOLO para este stack local. NUNCA commitear ni pushear este archivo.
COMPOSE_FILE=docker-compose.yml:registry/generated/micros.yml:docker-compose.override.yml
COMPOSE_PATH_SEPARATOR=:

MYSQL_ROOT_PASSWORD=<elegir una>
<SERVICIO>_DB_PASSWORD=<elegir una>          # ej. USERS_DB_PASSWORD
<SERVICIO>_FRONT_URL=http://localhost:4200   # ej. USERS_FRONT_URL

<SERVICIO>_IMAGE=<servicio>:local            # ej. USERS_IMAGE=tpi-users:local
GATEWAY_IMAGE=<dejar el default de .env.example, no hace falta tocarlo>

# Completar igual aunque no se vaya a levantar, por la validacion de arriba:
WEBAPP_IMAGE=<dejar el default de .env.example>
WEBAPP_PORT=<dejar el default de .env.example>
```

**Sobre Kafka: puede no ser tan opcional como parece.** Aunque el
`depends_on` del servicio diga `required: false`, el código puede construir
igual un consumer de Kafka al arrancar — si no hay ningún broker
configurado, revienta con algo como `No resolvable bootstrap urls given in
bootstrap.servers` (un crash duro, no un warning de reintento). Si pasa
esto: agregar `COMPOSE_PROFILES=kafka` al `.env` y sumar `event-bus` +
`kafka-init` a la lista de servicios del paso 3.

**Revisar variables nuevas que el compose base todavía no conoce.** Si la
rama que se prueba agregó una feature nueva al microservicio (ej. un
segundo factor, una encripción nueva), buscar en el código del micro qué
variables de entorno exige esa feature (`grep` por el nombre de la property
en `application.properties`/`application.yml`) — `tpi-system-compose` puede
no haberse actualizado todavía. Agregarlas al `.env` y al override del paso 2.

## Paso 1.5 — Credenciales del admin de prueba (si vas a necesitar un usuario logueado)

Aplica casi siempre, no solo si estás probando una feature de login: **el
Gateway valida identidad para TODO lo que no sea un endpoint público**, así
que si el microservicio que estás probando no es `users-service` mismo, igual
vas a necesitar loguear un usuario contra `users-service` para que el
Gateway le arme los headers de identidad antes de pegarle a tu micro.

`AdminBootstrap` (en `tpi-users`) crea, al arrancar el stack de cero, un
admin con el email y la contraseña que puso **quien levantó el stack** en su
propio `.env` (`ADMIN_BOOTSTRAP_EMAIL` / `ADMIN_BOOTSTRAP_PASSWORD`) — no es
un valor fijo ni documentado en ningún otro lado, cada persona pone el suyo.
Para usarlas (o para que un agente las sepa sin que nadie las pase a mano),
leer directo del `.env` de quien levantó el stack:

```bash
grep -E "ADMIN_BOOTSTRAP_(EMAIL|PASSWORD)" tpi-system-compose/.env
```

Si esas variables no están todavía en el `.env` (son nuevas, ver nota de
Kafka/variables arriba), completarlas ANTES del primer `docker compose up`
— `AdminBootstrap` solo corre una vez, al nacer la base vacía. Si el stack
ya estaba levantado sin esas variables, la forma más simple de que tomen
efecto es `docker compose down -v` (vuelve a sembrar todo desde cero) y
repetir el paso 3.

El `userId` del admin (hace falta para leer su 2FA o tocar su fila a mano,
ver más abajo) sale de loguear una vez y mirar el claim `sub` del JWT
`fu_at`, o directo de la base:

```bash
docker exec mysql mysql -uroot -p"$(grep MYSQL_ROOT_PASSWORD tpi-system-compose/.env | cut -d= -f2)" \
  -D users -e "SELECT id FROM users WHERE email='$(grep ADMIN_BOOTSTRAP_EMAIL tpi-system-compose/.env | cut -d= -f2)';"
```

## Paso 2 — `docker-compose.override.yml` (local, nunca se commitea)

Crear este archivo en la raíz de `tpi-system-compose`, al lado del
`docker-compose.yml` base. Docker Compose **mezcla** este archivo con el
base por servicio (no hace falta repetir lo que ya está, solo agregar lo
que cambia):

```yaml
# ⚠️ TEMPORAL — SOLO para este stack local. NUNCA commitear ni pushear este archivo.
services:
  <nombre-del-servicio>: # ej. users-service
    image: <servicio>:local # debe coincidir con <SERVICIO>_IMAGE del .env
    build:
      context: ../<repo-del-servicio> # ej. ../tpi-users
      dockerfile: Dockerfile
    environment:
      <VARIABLE_NUEVA>: ${<VARIABLE_NUEVA>:?falta <VARIABLE_NUEVA> en .env}

  # Sin nginx/webapp de por medio, el Gateway no publica su puerto al host
  # por defecto (solo nginx lo hace en el flujo completo). Publicarlo para
  # que npm run dev / proxy.conf.json pueda pegarle directo.
  api-gateway:
    ports: ['127.0.0.1:8080:8080']
```

Si no está ya en el `.gitignore` del repo, agregar una línea para
`docker-compose.override.yml`.

## Paso 3 — Levantar solo lo necesario

Nunca usar `docker compose up -d` a secas (eso trae los ~12 microservicios).
Listar explícitamente los servicios que hacen falta:

```bash
cd tpi-system-compose
docker compose up -d --build mysql mysql-user-init redis eureka <nombre-del-servicio> api-gateway
# + event-bus kafka-init si hizo falta el perfil kafka (ver paso 1)
docker compose ps
```

**Si el microservicio que estás probando NO es `users-service`:** igual casi
siempre hace falta sumarlo a la lista (con su propia base, aunque sea con la
imagen publicada en vez de construirlo local — no hace falta el `build` del
paso 2 para él). El Gateway valida el JWT contra la JWKS que publica
`users-service` (`JWKS_URI`) y necesita loguear a alguien ahí para armar los
headers de identidad del resto de las rutas — sin él, cualquier endpoint que
no sea público devuelve `401` aunque tu micro esté perfecto.

`--build` fuerza reconstruir la imagen local cada vez (importante después de
cada cambio de código). La primera vez tarda — el microservicio suele tener
un `start_period` de ~60s antes de que el healthcheck empiece a contar, y el
Gateway espera a que esté `healthy` antes de arrancar: presupuestar 2 a 3
minutos. Confirmar con `docker compose ps` (columna `STATUS`, tiene que
decir `healthy`) o `docker inspect -f '{{.State.Health.Status}}' <contenedor>`.

**Si falla por "Access denied for user 'root'"`en`mysql-user-init`:** hay
un volumen de MySQL de una corrida anterior con otra contraseña de root
guardada, que no coincide con la nueva del `.env`. Si no hay datos que
importe perder: `docker compose down -v` (borra los volúmenes) y repetir
este paso — MySQL va a inicializar de cero con la contraseña actual.

**El healthcheck del Gateway usa su puerto de management (normalmente
`8081`), no el público (`8080`).** Si se prueba manualmente con `curl` contra
`/actuator/health/...` en el puerto público y da `404`, no es necesariamente
un error — probar en cambio contra un endpoint real de la API, por ejemplo:

```bash
curl -s http://localhost:8080/api/<servicio>/public/<algun-endpoint-publico>
```

**Ese mismo `curl`, recién levantado el stack, puede dar `503` aunque todo
esté `healthy`** — causa DISTINTA a la del cold-start de BCrypt (ver
Troubleshooting): el Gateway recién arrancado todavía no tiene en su caché
local de Eureka el registro de `users-service` (`No servers available for
service: users-service` en `docker compose logs api-gateway`). Es
propagación normal de Eureka, no un error — reintentar a los 20-30s alcanza.

Si algo no arranca: `docker compose logs <servicio>`.

## Paso 4 — Frontend

Correr el front normal, sin dockerizar: `npm run dev`.

**Revisar `proxy.conf.json` antes de probar un flujo autenticado.** Varias
entradas (una por Tema) apuntan **directo** al microservicio en su puerto
local, sin pasar por el Gateway y sin headers de identidad — sirven para
probar pantallas sueltas, pero **no alcanzan si la feature depende de que el
Gateway valide el JWT y arme la identidad** (login, cualquier gate, cualquier
endpoint que dependa de `X-User-Id`/`X-User-Roles`). Para esos casos, cambiar
momentáneamente (sin commitear, y revertir antes de terminar) el `target` de
la entrada específica del Tema a `http://localhost:8080` (el Gateway).
Angular necesita reiniciarse para tomar el cambio.

## Paso 4.5 — Sesión única del Gateway vs. sesiones múltiples de `tpi-users` (si necesitás loguearte para probar algo)

Aplica a cualquier prueba autenticada, no solo a features de login en sí —
vas a chocar con esto apenas el usuario que logueaste (para probar TU
micro, o `users-service` mismo) pegue a `GET /me` o a cualquier ruta
privada: login + 2FA dan `200`,
pero la siguiente request privada da `401 session-closed`
("La sesión ya no existe. Sign in again.") **aunque los tokens sean
recién emitidos**. No es un bug de tu feature.

**Causa, confirmada leyendo el código de los dos repos:** el Gateway
(`tpi-api-gateway/.../security/SessionValidator.java`, comentario propio
"v5 - single session") hace una única lectura a Redis por request:
`GET session:{userId}` (sin sid), y espera que el VALOR sea el sid vigente —
modelo de "una sola sesión por usuario". `tpi-users`
(`RedisTokenStore.saveSession()`, feature de sesiones múltiples /
`SessionManagementService`, listar y cerrar sesiones activas) sólo escribe
`session:{userId}:{sid}` en cada login; la clave vieja `session:{userId}`
queda **solo para lectura/limpieza** de sesiones de antes de esa migración,
nunca se vuelve a escribir. Resultado: cualquier login nuevo es invisible
para el Gateway (imagen publicada) y se rechaza. En producción no se nota
porque ahí Gateway y `users-service` están desplegados en versiones ya
sincronizadas entre sí — es un desacople real entre los dos repos, vale la
pena avisarle al equipo/dueños de ambos, no es algo para arreglar en tu rama.

**Workaround para este stack local** (no toca código, no se commitea nada):
un loop que espeja el sid más reciente de cada `sessions:{userId}` (el
índice ordenado que sí escribe `tpi-users`) hacia la clave `session:{userId}`
que el Gateway necesita.

**Importante — correrlo DENTRO del contenedor de Redis, no desde la terminal
del host.** La primera versión de este workaround hacía `docker exec redis
redis-cli ...` en cada vuelta del loop desde el host — probado a fondo (ver
abajo): cada invocación de `docker exec` tarda **~300-400ms** en Windows con
Git Bash/Docker Desktop (el costo es el propio `docker exec`, no el `sleep`
ni la consulta a Redis en sí). La request que el front dispara apenas
termina el 2FA (el primer `/me`) suele llegar **15-40ms** después de la
verificación — ningún loop que dependa de `docker exec` por fuera del
contenedor llega a tiempo, sin importar cuánto se baje el `sleep`. La
solución real es arrancar el loop UNA sola vez, con un único `docker exec`,
y que corra nativamente adentro del contenedor con el `redis-cli` que ya
trae (sin volver a cruzar la frontera host↔contenedor en cada vuelta):

```bash
# ⚠️ TEMPORAL — SOLO para este stack local. Este comando no crea ningún
# archivo (corre el loop adentro del contenedor), pero si lo volcás a un
# script, igual lleva este mismo header.
docker exec -d redis sh -c '
SYNC_LUA="local cursor = \"0\" repeat local res = redis.call(\"SCAN\", cursor, \"MATCH\", \"sessions:*\") cursor = res[1] for _, key in ipairs(res[2]) do local userId = string.sub(key, 10) local top = redis.call(\"ZREVRANGE\", key, 0, 0) if top[1] then redis.call(\"SET\", \"session:\" .. userId, top[1]) end end until cursor == \"0\" return \"OK\""
while true; do
  redis-cli EVAL "$SYNC_LUA" 0 >/dev/null 2>&1
done
'
```

`-d` lo deja corriendo en background dentro del contenedor (sobrevive
mientras el contenedor de Redis esté arriba, se pierde si se recrea — en ese
caso, volver a correr el comando). Todo el trabajo (buscar las claves,
calcular el sid más reciente, escribirlo) pasa en un único script Lua
(`EVAL`) ejecutado server-side en Redis, así que una vuelta del loop tarda
microsegundos, no cientos de milisegundos.

**Para parar el loop:** `docker exec redis pkill redis-cli` (o simplemente
recrear/reiniciar el contenedor de Redis).

**Aun con esto, puede hacer falta reintentar el login una o dos veces** — no
es una garantía absoluta, es reducir la ventana de la carrera de ~380ms a
~1ms. Si pasa, el mensaje es `401 session-superseded`
("Iniciaste sesión desde otro dispositivo, así que cerramos esta sesión
acá.") en vez de `session-closed` — mismo problema. **Esto SOLO pasa en
este stack local**, nunca en producción ni en un stack donde Gateway y
`users-service` están en versiones sincronizadas — ahí no existe el loop de
sync porque no hace falta, el Gateway ve la sesión directamente. Si el
mismo mensaje aparece en un entorno real, **no** es este problema,
investigar aparte.

La misma carrera puede manifestarse como **un botón que no responde al
primer click** (ej. "Retirar mi aceptación" u otra acción justo después de
loguear o de una acción que toca la sesión) y sí funciona al tocarlo de
nuevo un instante después: el click SÍ llegó, pero el request de fondo pudo
pisar una respuesta `401` mientras el loop todavía no había corregido la
clave. No hace falta recargar la página — alcanza con reintentar la acción.

**Si el formulario de login empieza a decir "Demasiados intentos" tras
varios reintentos seguidos** (rate limit real de la app contra fuerza
bruta, no de esta skill — se dispara fácil mientras se está reintentando un
login por la carrera de arriba): esperar el tiempo que indica el mensaje, o
—mucho más rápido para seguir probando ya— borrar las claves de rate limit
de ese email directo en Redis (es solo estado de prueba, no afecta nada
real):

```bash
docker exec redis redis-cli DEL \
  "ratelimit:lock:2fa:<email>" \
  "ratelimit:strikes:2fa:<email>" \
  "ratelimit:2fa:<email>"
```

Al reintentar, **recargar la página antes de volver a escribir** — si se
reusa el mismo formulario sin recargar, el campo de email puede quedar con
el valor anterior sin limpiarse y el nuevo texto se concatena en vez de
reemplazarlo.

**No mezclar un login por `curl` y uno por navegador para el mismo usuario
en paralelo** — el modelo de sesión única del Gateway hace que el más nuevo
reemplace (`SUPERSEDED`) al anterior, así que un `curl` de prueba corrido
mientras alguien está logueado en el navegador lo va a desloguear. Probado:
mezclarlos no solo invalida UNA sesión — puede encadenar varios
`session-superseded` seguidos (cada reintento compite con el anterior, que
también alcanzó a crear una sesión válida), no es solo "esperar un toque".
Si pasa, lo más simple es dejar de mezclar — loguear de nuevo solo desde
donde se está probando, sin ningún `curl` de por medio para ese usuario — y
reintentar una vez más.

## Paso 4.6 — 2FA sin servidor de mail

Igual que el resto de la plataforma en local (ver "Known traps" del
`AGENTS.md` del micro): no hay servidor de mail, así que el código del 2FA
por email no llega a ninguna casilla. Leerlo directo de Redis, a partir del
email (no hace falta tener el `userId` a mano):

```bash
# ⚠️ TEMPORAL — SOLO para este stack local. Si se guarda en un archivo, NUNCA commitearlo ni pushearlo.
get_otp() {
  local email="$1"
  local pw; pw=$(grep MYSQL_ROOT_PASSWORD tpi-system-compose/.env | cut -d= -f2)
  local userId; userId=$(docker exec mysql mysql -uroot -p"$pw" -D users -N \
    -e "SELECT id FROM users WHERE email='$email';" 2>/dev/null)
  docker exec redis redis-cli GET "2fa:$userId"
}
get_otp admin@frc.utn.edu.ar
```

El `challenge_id` (el otro dato que pide `/auth/2fa/verify`) lo devuelve la
respuesta de `POST .../auth/login`, no hace falta buscarlo en ningún lado.

## Paso 5 — Apagar

```bash
docker compose down        # conserva los datos (las bases quedan con lo que se cargó)
docker compose down -v     # borra también los volúmenes (bases limpias)
```

## ⚠️ Obligatorio antes de CUALQUIER commit o push

Nada de lo que usa esta skill está pensado para viajar a un commit. Es fácil
que algo temporal se cuele sin querer — un `proxy.conf.json` que se olvidó
de revertir, un script de debug suelto en la raíz del repo — así que esto
**no es opcional ni "si te acordás"**: correr esta verificación SIEMPRE
antes de `git add`/`git commit`/`git push`, en cada repo que se haya tocado
durante la prueba (`tpi-users`, `2026-PIV-TPI-FE`, `tpi-system-compose`):

```bash
check_no_leftovers() {
  echo "== git status ($(basename "$PWD")) =="
  git status --short
  echo
  echo "== diff de archivos sensibles (debe salir vacío) =="
  git diff -- proxy.conf.json docker-compose.override.yml .env 2>/dev/null
}
check_no_leftovers
```

Atajo visual: cualquier archivo nuevo que esta skill te hizo crear lleva el
header `# ⚠️ TEMPORAL — SOLO para este stack local...` como primera línea
(ver la regla de etiquetado al principio de este documento). Si `git status`
muestra un archivo con ese header adentro, es una señal inequívoca de que no
tiene que estar en el commit.

Revisar la salida a mano contra esta lista — si aparece CUALQUIERA de estos,
**no commitear todavía**:

- **`proxy.conf.json` con diff** (front) — significa que quedó apuntando al
  Gateway local en vez de a su target original. `git checkout --
proxy.conf.json` antes de seguir.
- **Cualquier script nuevo en la raíz o dentro de `src/`** (`sync-legacy-
session.sh`, `get_otp`, notas sueltas, logs de debug) — esos van en
  scratchpad o en una carpeta fuera del repo, nunca adentro. Si ya se creó
  adentro por error: borrarlo (no solo `git rm`, el archivo en sí) antes de
  commitear.
- **`.env` / `docker-compose.override.yml` de `tpi-system-compose` con
  contenido** — estos están gitignorados a propósito (si `git status` los
  muestra como modificados y no como "untracked ignorado", revisar que el
  `.gitignore` siga teniendo la línea correspondiente).
- Credenciales, tokens o passwords pegados en texto plano en cualquier
  archivo que SÍ se vaya a commitear (código, tests, docs) — ni siquiera los
  de prueba local.

Si el único cambio real de la sesión de trabajo es código de la feature (lo
esperable), `git status` después de este chequeo no debería mostrar nada
relacionado con el stack local — solo los archivos que realmente se
modificaron a propósito.

## Troubleshooting rápido

| Síntoma                                                                                                                                                                                 | Causa probable                                                                                                                                                                                                                                                                                                                                                                                                              |
| --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Compose falla antes de levantar nada, "missing X in .env"                                                                                                                               | Falta una variable `:?` en `.env` de un servicio que NO se va a levantar — igual hay que completarla (ver paso 1)                                                                                                                                                                                                                                                                                                           |
| `mysql-user-init` falla con "Access denied for user 'root'"                                                                                                                             | Volumen de MySQL viejo con otra contraseña — `docker compose down -v` si no hay datos que perder                                                                                                                                                                                                                                                                                                                            |
| El microservicio no arranca, "No resolvable bootstrap urls"                                                                                                                             | Kafka no es tan opcional como parece — sumar el perfil `kafka` (ver paso 1)                                                                                                                                                                                                                                                                                                                                                 |
| El microservicio no arranca, falta otra env var                                                                                                                                         | Buscar la property exacta en el código del micro — `tpi-system-compose` puede estar desactualizado                                                                                                                                                                                                                                                                                                                          |
| `curl` a `/actuator/health` en el puerto público da 404                                                                                                                                 | Normal — el healthcheck usa el puerto de management, no el público. Probar un endpoint real de la API                                                                                                                                                                                                                                                                                                                       |
| `docker compose ps` nunca marca `healthy`                                                                                                                                               | Ver `docker compose logs <servicio>`                                                                                                                                                                                                                                                                                                                                                                                        |
| El front pega 401 en todo                                                                                                                                                               | El Gateway no está delante — revisar el paso 4 (`proxy.conf.json`)                                                                                                                                                                                                                                                                                                                                                          |
| `COMPOSE_FILE` no toma el override                                                                                                                                                      | Confirmar que `docker-compose.override.yml` está en la lista de `COMPOSE_FILE` del `.env`                                                                                                                                                                                                                                                                                                                                   |
| Login + 2FA dan `200`, pero `GET /me` (o cualquier ruta privada) da `401 session-closed`/`session-superseded` de inmediato                                                              | Desacople Gateway (sesión única) vs. `tpi-users` (sesiones múltiples) — ver Paso 4.5, tiene el workaround completo                                                                                                                                                                                                                                                                                                          |
| El `curl`/front da `503` recién levantado el stack aunque `docker compose ps` ya marque todo `healthy`                                                                                  | Eureka todavía no le propagó al Gateway el registro de `users-service` (`No servers available for service: users-service` en sus logs) — distinto del 503 de BCrypt (ver más abajo). Esperar 20-30s y reintentar, ver Paso 3                                                                                                                                                                                                |
| Tarda en iniciar sesión / avisa "iniciaste sesión desde otro dispositivo" (`session-superseded`) sin que nadie haya abierto otra sesión, y al reintentar un instante después entra bien | Carrera del workaround del Paso 4.5. Si el loop corre por fuera del contenedor (`docker exec` por vuelta) la carrera es real y frecuente — correrlo DENTRO del contenedor (ver Paso 4.5) la reduce mucho, aunque puede seguir pasando ocasionalmente. **SOLO pasa en este stack local**, nunca en un entorno real                                                                                                           |
| Un botón de una acción que toca la sesión (ej. "Retirar mi aceptación") no responde al primer click y sí al segundo                                                                     | Misma carrera del Paso 4.5 — el click llegó pero el request de fondo pisó un `401` transitorio. No hace falta recargar la página, alcanza con reintentar la acción                                                                                                                                                                                                                                                          |
| El 2FA pide un código que nunca llega a ningún mail                                                                                                                                     | No hay servidor de mail en local — ver Paso 4.6, se lee directo de Redis                                                                                                                                                                                                                                                                                                                                                    |
| `POST .../auth/login` da `503 service-unavailable` la primera vez que se prueba tras levantar el stack                                                                                  | Normal — BCrypt costo 12 en una JVM recién arrancada excede el timeout del circuit breaker. Reintentar una vez alcanza; si pasa siempre (no solo la primera vez), ahí sí es un problema real                                                                                                                                                                                                                                |
| Un usuario de prueba queda repitiendo una pantalla de onboarding/cambio de contraseña obligatorio que no es parte de lo que estás probando                                              | Son gates de otras features (`mustChangePassword`, `firstLogin`/`guidedTourCompleted` del account gate), no de la tuya. Para no perder tiempo en una pantalla ajena: `UPDATE users SET must_change_password=0, first_login=0, guided_tour_completed=1 WHERE email='...';` directo en la base de prueba (nunca en una base real)                                                                                             |
| Un campo que debería bloquear (ej. un gate) no lo hace, pero el endpoint protegido SÍ devuelve 403 al llamarlo directo                                                                  | El 403 server-side puede estar bien y el front simplemente no se entera porque lee un campo calculado de `/me` para decidir si redirige proactivo — comparar la lógica de ese cálculo contra el endpoint protegido real antes de asumir que es un problema de infraestructura; puede ser un bug genuino de la feature (nos pasó: ver `UserService.me()`, `reacceptanceRequired` no contemplaba el caso "nunca aceptó nada") |

---

## Ejemplo aplicado: TyC (Términos y Condiciones, `tpi-users`)

Para probar la feature de TyC (`feature/terms-of-service`) de punta a punta
(login → gate → aceptar/revocar):

- Servicios: `mysql mysql-user-init redis eureka event-bus kafka-init users-service api-gateway`
  (Kafka hizo falta de verdad — `users-service` crea un consumer al
  arrancar y revienta sin broker).
- `TOTP_ENCRYPTION_KEY` — mapea a `users.totp.encryption-key` en `tpi-users`
  (`src/main/resources/application.properties`), sin default. Generarla con
  `openssl rand -base64 32`. **Ya no es una variable sorpresa**: desde que
  `tpi-system-compose` sumó soporte nativo de TOTP (`feature/users-totp-
encryption-key`), está en `.env.example` y el `docker-compose.yml` base ya
  se la pasa a `users-service` con default vacío (`:-`, no `:?`) — sigue
  haciendo falta ponerle un valor real en el `.env` propio, pero ya no hace
  falta agregarla a mano al override (el override puede seguir
  declarándola con `:?` si se prefiere que falle fuerte en vez de arrancar
  con una clave vacía — es la versión más estricta, no hace daño tenerla ahí
  también).
- `USERS_FRONT_URL=http://localhost:4200`, `ADMIN_BOOTSTRAP_PASSWORD=<elegir
una>` (necesaria para loguear como el admin de bootstrap y probar el
  escenario de primer login sin formulario).
- Confirmado con `curl http://localhost:8080/api/users/public/legal/terms`
  → `200` con la versión v1 sembrada, pasando por todo el stack.
- **Probado de punta a punta en el navegador real** (no solo `curl`): login →
  2FA (código leído de Redis, Paso 4.6) → cambio de contraseña obligatorio →
  gate de TyC (2a) → aceptar → perfil → "Retirar mi aceptación" (revocar,
  cierra sesión al toque) → loop confirmado en la base
  (`terms_acceptances` queda con el log `ACCEPTED`/`REVOKED`). Hizo falta el
  workaround del Paso 4.5 para que el navegador pasara de `/me`.
- De paso salió un bug real de la feature (no de infraestructura): `/me`
  devolvía `terms_reacceptance_required: false` para una cuenta que nunca
  aceptó nada (el 403 del gate server-side sí bloqueaba bien, pero el front
  no redirigía solo porque confía en ese campo) — ver la fila de
  Troubleshooting sobre "un campo no bloquea pero el 403 sí".
- **Esta skill se re-probó completa, de punta a punta, simulando a alguien
  que la sigue por primera vez**: `docker compose down -v`, `.env` y
  `docker-compose.override.yml` borrados y recreados solo con lo que dice
  este documento, stack levantado de cero, credenciales obtenidas con el
  comando del Paso 1.5, 2FA con `get_otp` del Paso 4.6, login real por
  navegador. De esa segunda vuelta salieron dos cosas que esta versión del
  documento ya incorpora: el 503 de Eureka (Paso 3) y que el workaround de
  sesión tenía que correr DENTRO del contenedor de Redis para ser
  efectivo (Paso 4.5) — la primera versión, con `docker exec` por fuera en
  cada vuelta, perdía la carrera casi siempre en este entorno (Windows).
- **Ronda posterior — aceptación prematura de una versión `SCHEDULED`**:
  probado de punta a punta que aceptar desde el perfil la "próxima versión"
  (todavía `SCHEDULED`, no vigente) ya no pisa `acceptedTermsVersion` ni
  bloquea al usuario con la vigente — queda guardado aparte en
  `preAcceptedTermsVersion` y el `TermsVersionActivationJob` lo traslada
  solo cuando esa versión pasa a `ACTIVE`. También se agregó
  `POST .../me/terms/withdraw-pre-acceptance` para retirar esa aceptación
  temprana sin cerrar sesión (a diferencia de `.../terms/revoke`, que sí la
  cierra porque toca la aceptación real). De paso salió otro bug real
  (no de infraestructura): aceptar la próxima versión pisaba la aceptación
  de la vigente y el gate volvía a bloquear en el siguiente request — mismo
  patrón de la fila de Troubleshooting sobre bugs reales encontrados
  probando con el Gateway real.

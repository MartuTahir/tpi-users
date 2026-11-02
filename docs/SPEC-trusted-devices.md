# Dispositivos de confianza (US 9766 · `DEC-56`)

Backend de `tpi-users`. Tarea Taiga #9791 (implementación) y #9790 (política). El frontend no entra acá.

## Decisión

Después de verificar el segundo factor, el usuario puede **recordar el navegador**. En los logins siguientes, **si la contraseña es correcta** y el navegador presenta su cookie de confianza, `POST /login` emite la sesión directamente y no pide código.

Esto **revierte** una decisión previa («2FA obligatorio en cada login, sin dispositivos de confianza», `SPEC-users-service` §12.2 y `SPEC-totp-second-factor`). La reemplaza con límites explícitos:

1. **Siempre contraseña.** La cookie nunca reemplaza credenciales ni autoriza otra cosa que saltear el código de `/login`.
2. **Por (usuario, navegador).** Un mismo navegador puede ser de confianza para varios usuarios, cada uno independiente (cookie `fu_td_<id>` por usuario).
3. **Tope configurable por el administrador**: parámetro de Backoffice, entero **0 a 10**, **default 5**. `0` apaga la función. Users solo lo consume.
4. **Vence a los 10 días sin uso** (ventana deslizante). El token **rota en cada uso**; reutilizar uno ya rotado se trata como robo y revoca todos los del usuario.
5. **Acciones reforzadas siguen exigiendo 2FA en vivo**: la baja de ADMIN y el código de emergencia mandan `force_challenge: true`.
6. **Sin avisos al usuario.** No se envía mail ni notificación por altas, bajas ni robo detectado. Solo **auditoría** por eventos (outbox). No hay `EmailType` nuevo. Esto relaja el CA3 de la US («auditado y avisado» pasa a «auditado»); el aviso de acceso desde un dispositivo nuevo (US #9231) sigue igual.

## Redis

| Clave | Valor | TTL |
|---|---|---|
| `trusted_device:{userId}:{deviceId}` | JSON `TrustedDeviceData` (sin UA crudo, solo el hash del token) | 10 d |
| `trusted_devices:{userId}` | ZSET: miembro `deviceId`, score = último uso | 10 d |
| `trusted_device_token:{tokenHash}` | `userId:deviceId` | 10 d |
| `rotado:trusted_device:{tokenHash}` | `userId:deviceId:rotatedAtMs` | 48 h |
| `trusted_devices_revoked_at:{userId}` | epoch de la última revocación masiva; un token con `tokenIssuedAt <` ese valor es inválido (uno emitido en el mismo milisegundo sobrevive: la revocación borra todo lo que existía, así que lo que queda con ese sello se registró después) | 10 d |

El token son 32 bytes aleatorios en Base64url (43 caracteres); en Redis solo vive su SHA-256. Los prefijos no pisan el namespace `refresh:`. Cada cambio de estado es un script Lua atómico (`TrustedDeviceScripts`): `ROTATE` → `Rotated | Reused | GraceReplay | Dropped | Unknown`, `REGISTER`, `TRIM`, `DELETE`, `REVOKE_ALL`, `UNDO_ROTATE`. Techo duro de 10 por usuario en el script, aunque el parámetro llegara mal.

**Ventana de gracia.** Si llega una cookie que acaba de rotarse (dentro de `reuse-grace`), es casi siempre una request paralela del mismo navegador que perdió la carrera. El `login` la trata como no confiable: **pide el segundo factor**, no revoca nada y no escribe una cookie nueva, porque la ganadora ya escribió la suya. Se decidió así a propósito, del lado seguro: contar `GRACE` como confiable dejaría pasar sin código a quien presente un token recién rotado. El costo es que una request paralela puede pedir el código una vez; con `remember_device` en el `2fa/verify` posterior el navegador conserva su cookie vigente.

`RedisTokenStore.deleteSession(userId)` revoca también todos los dispositivos de confianza: es el único punto que cubre cambio y reset de contraseña, `deactivate`, `changeRole` y `revokeTerms`.

## Cookie `fu_td_<id>`

`<id>` = primeros 12 hex del SHA-256 del `userId`. **Path `/api/users/`**, HttpOnly, SameSite=Strict, `Secure` según `users.cookie.secure`, Max-Age 10 d, sin `Domain`. Se lee **después** de validar la contraseña, cuando ya se conoce el usuario. **No se borra en logout.** Se borra al revocar ese dispositivo, al detectar robo y cuando es inválida o vencida; al cambiar la contraseña se limpia, como mejor esfuerzo, la propia.

## Contrato HTTP

- `POST /api/users/public/auth/login`: acepta `force_challenge` (opcional). Con cookie válida responde la **sesión** (`{expires_in, trusted_device:true}` + cookies `fu_at`, `fu_rt`, `fu_did` y la `fu_td_<id>` rotada). Si no, el desafío de siempre, que suma `remember_device_allowed` (= tope > 0 y sin cambio de contraseña forzado pendiente, porque ese cambio revoca todos los dispositivos, DEC-56).
- `POST /api/users/public/auth/2fa/verify`: acepta `remember_device` (opcional, default `false`). La respuesta suma `trusted_device` (`true` solo si se registró). Es **best-effort**: nunca rompe el login. Con código `EM-…`, tope 0 o un cambio de contraseña forzado pendiente, `remember_device` se ignora (el servidor lo revalida: el flag del body lo controla el cliente).
- `GET /api/users/auth/trusted-devices` → `{max_devices, trimmed, items:[{id, name, device, browser, ip_address, country, city, created_at, last_used_at, current}]}`. Recorta antes lo que exceda el tope; `Cache-Control: no-store`. El recorte ocurre en Redis y no abre una transacción SQL: su auditoría (`TRUSTED_DEVICE_REMOVED` con motivo `LIMIT_REDUCED`) se escribe aparte y es best-effort, para no atar una lectura a un commit.
- `PATCH /api/users/auth/trusted-devices/{id}` con `{"name": "Notebook de casa"}` → 200 con el item actualizado (misma forma que un item de la lista, `current` incluido) y `Cache-Control: no-store`. Se hace trim; `null`, vacío o solo espacios borra el nombre; máximo 40 caracteres y sin caracteres de control (si no, 400 `validation`). Id mal formado, inexistente o ajeno ⇒ 404 `trusted-device-not-found`. Es atómico (Lua con `SET … KEEPTTL`, que además devuelve el dispositivo ya guardado, sin una segunda lectura que un desalojo pueda dejar sin resultado): no cambia el TTL, el ranking por último uso ni el token, y **no genera evento de auditoría** (renombrar no es alta ni baja). Un dispositivo nuevo nace sin nombre.
- `DELETE /api/users/auth/trusted-devices/{id}` → 204. Inexistente, ajeno, vencido o mal formado ⇒ 404 `trusted-device-not-found`, uniforme.
- `DELETE /api/users/auth/trusted-devices` → 204. Revoca **todos** (incluido el actual). Idempotente.

## Casos

| Caso | Comportamiento |
|---|---|
| Cookie ausente | 2FA normal |
| Mal formada | Se trata como ausente y se borra, sin consultar Redis |
| Desconocida, vencida, descartada o revocada | 2FA y se borra |
| Cookie de otro usuario (otro nombre) | Ni se lee |
| Cookie propia con token ajeno | Se ignora; no se revoca ni se toca al otro |
| SO distinto al registrado | 2FA, sin revocar ni rotar |
| Token ya rotado, fuera de la gracia (10 s) | Robo: revoca todos + evento + borra cookie + 2FA |
| Token ya rotado, dentro de la gracia | 2FA, sin revocar (carrera entre dos logins) |
| Fuera del ranking tras bajar el tope | Se honra igual (acaba de probar contraseña): al rotar pasa a ser el más reciente y se descartan los demás hasta el tope |
| Contraseña incorrecta con cookie válida | 401; el token no se consulta ni rota |
| `force_challenge` | Ignora la cookie; no rota ni borra |
| Tope 0 | No se honra ni se registra; lo existente se purga (no revive si luego se sube) |
| Redis falla al consultar | Fail-closed: 2FA normal |
| Redis falla al registrar | El login sigue sin cookie |
| Falla la transacción | `OnRollback` (DEC-47) deshace la rotación o el alta |
| Respuesta perdida tras rotar, reintento fuera de gracia | Falso positivo de robo: **riesgo aceptado** |

## Tope configurable

El parámetro vive en Backoffice (G06); Users lo lee con token de servicio (`GET /api/backoffice/parameters/{key}`, scope `backoffice.parameters.read`) y usa el hint de Kafka `GLOBAL_CONFIGURATION_CHANGED` (`payload.param_key`) solo para disparar la lectura. La clave llega por `BACKOFFICE_TRUSTED_DEVICE_KEY` (`users.trusted-device.backoffice-key`); vacía, no se lee y rige el default. **Válido** = entero en `[0, 10]`; cualquier otro valor se descarta y se conserva el último bueno. Misma regla de versión que `InstitutionalDomainsProvider`. Mientras Backoffice no responda rige **5** (valor de arranque, ver el contrato de parámetros globales §6.1).

Cada organización puede fijar su propio tope, de 0 a 10, en `organizations.trusted_devices_max`: lo cambian su administrador (`PUT /api/users/me/organization/settings/trusted-devices`, permiso `users.organization.write`) y el operador de plataforma (`PUT /api/users/platform/organizations/{id}/settings/trusted-devices`, permiso `platform.organization.write`). Con `NULL` rige PAR-27, igual que para las cuentas de plataforma, que no tienen organización. `TrustedDeviceLimits` resuelve el tope de cada usuario. Se lee de la base de Users, sin llamar a Backoffice; es una sola consulta (usuario y organización juntos). Si esa lectura falla en el login no se ofrece recordar el dispositivo, se pide el segundo factor y no se descarta ninguno; en la pantalla de dispositivos la lista responde error sin recortar nada. Cada cambio queda en `organization_trusted_devices_audit` con quién lo hizo y el valor anterior y nuevo. El valor de la organización manda sobre PAR-27 en los dos sentidos: PAR-27 en 0 no apaga a una organización que fijó el suyo; para apagarla, el operador de plataforma cambia el valor de esa organización.

Los cambios se aplican de forma perezosa y determinista (login con cookie, `GET` de la lista y alta), sin barrido global:

- **Bajar** (5→2): se conservan los `tope` de uso más reciente; el dispositivo con el que se entra nunca se descarta por esto.
- **Subir**: sin efecto sobre lo existente.
- **0**: se purga perezosamente.

## Auditoría

Eventos en `identity.audit.events` (outbox, misma transacción): `TRUSTED_DEVICE_ADDED`, `TRUSTED_DEVICE_REMOVED` (motivo `USER | EVICTED | LIMIT_REDUCED | SECURITY`), `TRUSTED_DEVICE_THEFT_DETECTED`. Ver `KAFKA-EVENT-CONTRACTS.md`. El cambio/reset de contraseña y las demás revocaciones masivas por cuenta borran los dispositivos sin emitir `TRUSTED_DEVICE_REMOVED` por cada uno (el store no publica); el evento de la cuenta ya queda auditado (`PASSWORD_CHANGED`, `ROLE_CHANGED`, `ACCOUNT_DEACTIVATED`).

## Código

`TrustedDeviceService` (toda la lógica; `AuthService` solo delega), `TrustedDeviceCookieService`, `TrustedDeviceTransport` (cookie sin tipos HTTP), `TrustedDeviceAudit`, `TrustedDeviceStore` / `RedisTrustedDeviceStore` / `TrustedDeviceScripts`, `TrustedDeviceProperties` (`users.trusted-device.*`), `TrustedDeviceLimitProvider`, `UserAgentLabels` (un único parser en `shared/web`). `BackofficeParameterClient` ya lee un parámetro entero por clave (`fetchIntegerParameter`) y el refresher lo lee en el mismo ciclo que los dominios.

## Pruebas

`TrustedDeviceServiceTest`, `TrustedDeviceCookieServiceTest`, `TrustedDeviceLimitProviderTest`, `UserAgentLabelsTest`, `BackofficeParameterClientTest`, `InstitutionalDomainsRefresherTest`, `GlobalParameterChangeListenerTest`, `ApiExceptionCodeTest`; ITs `RedisTrustedDeviceStoreIT` (Lua, concurrencia, undo, techo duro) y `TrustedDeviceIT` (HTTP real, cookie jar, atributos, dos usuarios en un navegador, replay, tope, revocaciones, auditoría, logs).

## Pendiente fuera de este repo

Backoffice debe registrar el parámetro (`INTEGER`, 0–10, default 5, owner `T01_USERS`, evento `GLOBAL_CONFIGURATION_CHANGED`); mientras tanto rige 5. `SPEC-api-gateway.md:1744` («sin dispositivos de confianza») se actualiza en el repo del gateway.

## Limitaciones conocidas (review)

- La auditoría de robo/baja se escribe en la transacción de `login`; si esa misma transacción hace rollback después (p. ej. por el cupo `2fa`), la revocación en Redis queda aplicada pero el evento se pierde.
- Un fallo del outbox dentro de `tryConsume`/`remember` marca la transacción como rollback-only; el login puede terminar en 500 aunque la función sea best-effort.
- Alta, baja o reset de TOTP y el cambio del buzón de respaldo no revocan los dispositivos de confianza (solo lo hacen las cinco rutas que llaman a `deleteSession`). Evaluar sumarlo.
- `revoked_at` y `tokenIssuedAt` usan el reloj de la JVM; con desfase entre instancias o el mismo milisegundo, un dispositivo recién registrado puede nacer inválido (queda un 2FA extra, no un acceso de más).
- Un marcador `rotado:*` sobrevive 48 h a la revocación: presentar un token viejo ya rotado vuelve a contar como robo.

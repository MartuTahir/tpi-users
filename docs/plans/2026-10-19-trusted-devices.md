> Nota: el plan se escribió como `DEC-55`; ese número ya lo usa «Secondary reset enumeration» en `SPEC-users-service` §18.6, así que la decisión quedó registrada como **`DEC-56`**.

# Plan: Dispositivos de confianza (US #9766 · G07 · Sprint 03)

## 1. Contexto y alcance

La US **[G07] Dispositivo de confianza** (Taiga ref 9766, id 9634647, Sprint 03, Should, 5 pts, asignada a Carignano Maximiliano) permite marcar un dispositivo como de confianza para no repetir el segundo factor en el equipo habitual. Tareas: **#9790** decisión/política (In progress), **#9791** backend, **#9792** frontend.

Somos Usuarios (G07: `tpi-users`, `tpi-api-gateway`, FE de auth/perfil). **No se toca código de otros equipos** (`tpi-backoffice`, UI kit): se dejan borradores de issue (Apéndice A) que se suben a GitHub **solo con confirmación previa**.

## 2. Decisiones

1. **Marcar solo al verificar el 2FA.** En `/profile` solo se lista y se revoca (uno o **todos**, siempre con mensaje de confirmación previo). (Ajustar el criterio de #9792 en Taiga, con confirmación.)
2. **Confianza por (usuario, navegador)**: un mismo dispositivo puede ser de confianza para varios usuarios, cada uno independiente (cookie `fu_td_<id>` por usuario).
3. **Tope configurable por el administrador**: parámetro global de Backoffice, **mínimo 0** (0 = función apagada), **máximo 10**, **default 5**. Nosotros solo consumimos. Al superar el tope se conservan los `tope` dispositivos de **uso más reciente** (LRU por `lastUsedAt`).
4. **TTL de 10 días deslizante**: cada uso con éxito lo reinicia. El token **rota en cada uso**; reutilizar uno ya rotado se trata como robo (se revocan todos los del usuario).
5. **Siempre contraseña**: la cookie solo saltea el 2FA de `/login`; nunca reemplaza credenciales ni autoriza nada más. La baja de ADMIN y el código de emergencia siguen exigiendo 2FA en vivo (`force_challenge`).
6. **Sin avisos al usuario**: no se envían mails ni notificaciones por altas, bajas ni robo detectado. Solo **auditoría** por eventos (outbox). Esto relaja el CA3 de la US ("auditado y **avisado**"): se actualiza el criterio en Taiga con acuerdo del PO y con confirmación.
7. **Sin atribución de herramienta** en commits, PRs ni issues (los `AGENTS.md` de users y FE la prohíben; el hook `commit-msg` del FE la rechaza).

## 3. Hechos del código que condicionan el diseño

- Las cookies de sesión HttpOnly ya están en `develop` (`SessionCookieService`: `fu_at` Path `/`, `fu_rt` Path `/api/users/`). Existe además `fu_did` (Path `/api/`), cookie de historial de dispositivos: **no se reutiliza**.
- Rigen **sesiones concurrentes** independientes (`SPEC-concurrent-session-management`, implemented, `f047e61e`).
- Hoy `/login` no emite sesión (devuelve un desafío) y `/2fa/verify` sí. El login con Google es el precedente de sesión sin 2FA.
- La baja de ADMIN y el flujo de código de emergencia usan `POST /login` como efecto colateral para que se envíe el código (`user-delete-dialog.component.ts:81-103`): hace falta `force_challenge`.
- `changeRole` no tiene step-up. Hay 5 llamadores de `deleteSession(userId)`: `PasswordService.change/confirmReset` y `UserService.deactivate/changeRole/revokeTerms`.
- `ROTATE_REFRESH` (refresh tokens) no tiene ventana de gracia; la de la cookie de confianza es deliberada.
- ArchUnit: `auth` solo cruza a `users.services` por 4 puertas declaradas (no incluyen `UserAgentNormalizer`); `users` no toca Redis.
- Las specs vigentes dicen "sin dispositivos de confianza" (`SPEC-users-service.md:1178`, `SPEC-totp-second-factor.md:227`, `SPEC-api-gateway.md:1744`): se actualizan con un DEC nuevo (DEC-56).
- Backoffice (G06) es dueño de todos los `PAR-xx`; Users ya consume `PAR-16/17/24/26` con token de servicio, hint de Kafka y refresco periódico (`shared/parameters/`), hoy acoplado a una lista de dominios.
- FE: ruta `/profile` (`ProfilePageComponent`, pestaña `security`); los errores se identifican por el slug del `type` de problem+json; el 2FA se auto-envía al 6º dígito (`verify-2fa-page.component.ts:195-201`); kit instalado 0.9.0 vs pedido ^0.10.0.

## 4. Backend (`tpi-users`, tarea #9791)

### 4.1 Datos en Redis (dentro de `TokenStore`/`RedisTokenStore`, como sesiones y refresh)
- `trusted_device:{userId}:{deviceId}` → JSON `TrustedDeviceData(id, tokenHash, tokenIssuedAt, device, browser, osFamily, ipAddress, country, city, createdAt, lastUsedAt)`, TTL 10 d. No se guarda el UA crudo.
- `trusted_devices:{userId}` → ZSET (miembro `deviceId`, score = último uso): listar, rankear, recortar y revocar.
- `trusted_device_token:{tokenHash}` → `userId:deviceId`, TTL 10 d.
- `rotado:trusted_device:{tokenHash}` → `userId:deviceId:rotatedAtMs`, TTL 48 h.
- `trusted_devices_revoked_at:{userId}` → epoch de la última revocación masiva (TTL 10 d); un dispositivo con `tokenIssuedAt <= revoked_at` es inválido. Cierra la carrera del borrado no atómico.
- Token: 32 bytes aleatorios en base64url (43 caracteres); en Redis solo su SHA-256. Los prefijos no pisan el namespace `refresh:`.
- Scripts Lua atómicos (modelo `RedisTokenStore.java:49-173`): `ROTATE_TRUSTED_DEVICE` → `Rotated | Reused | GraceReplay | Unknown` (incluye la comprobación de ranking, ver 4.3); `REGISTER_TRUSTED_DEVICE` (alta + descarte por último uso hasta `tope-1`); `TRIM_TRUSTED_DEVICES` (recorte al tope, devuelve los descartados); `DELETE_TRUSTED_DEVICE`; `UNDO_ROTATE`/`UNDO_REGISTER` (compensación).
- `revokeAllTrustedDevices(userId)` se invoca desde `deleteSession(UUID)` (`RedisTokenStore.java:329-338`), único punto que cubre cambio/reset de contraseña, `deactivate`, `changeRole` y `revokeTerms`. `users/` llega por `EphemeralTokenService`, que ya delega.
- Todo está indexado por `userId`: el mismo equipo aparece en la lista de cada usuario que lo confió; revocar, cambiar la contraseña o descartar a uno no afecta a los demás; el tope se cuenta por usuario.

### 4.2 Cookie `fu_td_<id>` (una por usuario)
- `<id>` = primeros 12 hex de SHA-256(`userId`). Se lee con `request.getCookies()` (como `fu_did`) **después** de validar la contraseña, cuando ya se conoce el `userId`.
- **Path `/api/users/`** (cubre `/public/auth/login`, `/2fa/verify` y `/auth/trusted-devices`), HttpOnly, SameSite=Strict, Secure por `users.cookie.secure`, Max-Age 10 d, sin `Domain`. Borrarla exige el mismo Path.
- **No se borra en logout** (la confianza debe sobrevivir al logout). Se borra al revocar ese dispositivo, al detectar robo y cuando es inválida o vencida. En cambio de contraseña se revoca todo en el servidor y se limpia, como mejor esfuerzo, la cookie propia del navegador (`AuthPrivateController.java:158-159`).

### 4.3 Flujos
**`POST /public/auth/login`** (`AuthController.java:127`, `AuthService.login:143-209`): el controller pasa a recibir request/response (como `/2fa/verify`). Orden: rate limit → `verifyCredentials` → cuenta no pendiente → `clearRateLimit` → **nuevo**: si `maxDevices > 0 && !force_challenge` y existe la cookie del usuario → `TrustedDeviceService.tryConsume`.
- El script comprueba el **ranking por último uso** (`ZREVRANK < tope`): uno fuera de los `tope` más recientes se trata como descartado (se borra y se pide 2FA). Así una baja del tope rige de inmediato sin barrer a todos los usuarios.
- Aceptado ⇒ `completeLogin` (conserva historial/alerta de dispositivo nuevo e `issueTokenPair`), cookies `fu_at/fu_rt/fu_did` + `fu_td_<id>` rotada; responde `SessionResponse{expires_in, trusted_device:true}`; no consume el budget `2fa`.
- Si no, desafío normal. `LoginResponse` suma `remember_device_allowed` (= `maxDevices > 0`) para que el front sepa si ofrece el checkbox.
- Robo (token ya rotado, mismo usuario, fuera de gracia) ⇒ `revokeAll` + evento de auditoría + borrar cookie + desafío.

**`POST /public/auth/2fa/verify`**: `remember` opcional (default false). Tras verificar, con `remember`, tope > 0 y código no `EM-…`: registrar (o rotar la cookie válida del mismo usuario), descartar por último uso hasta `tope-1`, emitir la cookie. Es **best-effort**: nunca rompe el login. La respuesta lleva `trusted_device: true|false` (`true` solo si se registró), para que el front avise cuando se pidió recordar y no se pudo.

**Privados** (`AuthPrivateController`, `/api/users/auth/...`, `requirePerson`, `Cache-Control: no-store`):
- `GET /trusted-devices` → `{ max_devices, trimmed, items:[{id, device, browser, ip_address, country, city, created_at, last_used_at, current}] }`. Antes de responder recorta lo que exceda el tope; `trimmed` = cuántos quitó en esa llamada.
- `DELETE /trusted-devices/{id}` → 204 (si es el actual, borra la cookie). Inexistente, ajeno o mal formado ⇒ 404 `trusted-device-not-found`, uniforme.
- `DELETE /trusted-devices` → 204: revoca **todos** los del usuario (incluido el actual, cuya cookie se borra). Idempotente: sin dispositivos también responde 204.

**Auditoría** (outbox, misma transacción, `identityAuditEvents`): `TRUSTED_DEVICE_ADDED`, `TRUSTED_DEVICE_REMOVED` (motivo `USER | EVICTED | LIMIT_REDUCED | SECURITY`), `TRUSTED_DEVICE_THEFT_DETECTED`. Se documentan en `KAFKA-EVENT-CONTRACTS.md`. **No se envían mails ni notificaciones** (decisión 6): no hay `EmailType` nuevos, ni flag, ni cambios en Notificaciones. Sin migración SQL (la próxima libre sería V122).

**Gateway**: sin cambios (`/api/users/public/**` es pública, no toca `Cookie`/`Set-Cookie`; `force_challenge` viaja en el body). No hay test de varios `Set-Cookie` (serían cuatro): verificación manual o issue I-4.

### 4.4 Tope configurable (parte nuestra)
- **Dónde vive**: `PAR-nn` de Backoffice (panel real `/admin/parameters`; no `SYS-xx` ni `global-config-page`, que es un mockup). Se pide en I-1: `INTEGER`, **default 5**, rango **0–10**, owner `T01_USERS`, evento `GLOBAL_CONFIGURATION_CHANGED`. La clave entra por env `BACKOFFICE_TRUSTED_DEVICE_KEY`.
- **Qué recibimos**: `GET /api/backoffice/parameters/{key}` → `{key, value, version}` (token de servicio, scope `backoffice.parameters.read`, vía gateway) y el hint de Kafka (`payload.param_key`). **Válido** = entero en `[0, 10]`; cualquier otro valor se descarta y se conserva el último bueno (sin lectura previa rige 5). Misma regla de versión que `InstitutionalDomainsProvider` (mayor reemplaza; menor solo con segunda lectura que la confirme).
- **Rango en tres capas**: Backoffice lo rechaza con 400 (I-1); nosotros descartamos lo que llegue fuera de rango; y el script de Redis aplica un **techo duro de 10 por usuario** (`hard-max-devices`) aunque el parámetro viniera mal, para que nadie pueda sobrecargar el almacenamiento.
- **Qué enviamos**: al front, `remember_device_allowed` (login) y `max_devices` + `trimmed` (lista). El front no lee Backoffice.
- **Implementación** (sobre `shared/parameters/`): generalizar `BackofficeParameterClient` (hoy `List<String>`) a un parámetro entero por clave; ampliar `GlobalParameterChangeListener` (hoy filtra solo `domainKey`) a un conjunto de claves; reutilizar el ciclo del refresher (arranque + 5 min + `min-read-interval` 30 s); nuevo `TrustedDeviceLimitProvider`. Se protege con los tests existentes antes y después del refactor.
- **Cambios de valor** (sin barrido global; se aplican de forma perezosa y determinista en login con cookie, `GET` de la lista y alta):
  - **Bajar** (5→2): se conservan los `tope` de uso más reciente y se descarta el resto; el dispositivo con el que se entra nunca se descarta por esto (al rotar pasa a ser el más reciente). Cada descarte emite `TRUSTED_DEVICE_REMOVED`; el front muestra un aviso en la propia pantalla con `trimmed`.
  - **Subir**: sin efecto sobre lo existente.
  - **0**: no se registran nuevos ni se honra la cookie; `remember_device_allowed=false`; lo existente se purga perezosamente (no revive si luego se sube).

### 4.5 Clases y convenciones
- Paquete `auth/`: `services/TrustedDeviceService` (toda la lógica; **`AuthService` solo delega**, por PMD `GodClass`/`CognitiveComplexity`), `services/TrustedDeviceCookieService` (modelo `SessionCookieService`/`DeviceCookieService`), métodos nuevos en `store/TokenStore` + `store/impl/RedisTokenStore`, record `TrustedDeviceData`, DTOs en `auth/dto/`, `TrustedDeviceProperties` (record validado: `ttl=P10D`, `default-max-devices=5`, `hard-max-devices=10`, `reuse-marker-ttl=PT48H`, `reuse-grace=PT10S`).
- Etiquetas `device/browser/os`: **un solo parser** en `shared/` (ArchUnit impide usar `users.services.UserAgentNormalizer` desde `auth`); el mismo se usa al guardar y al comparar el SO.
- DTOs HTTP con `@JsonProperty("snake_case")` por campo (`SnakeCaseContractTest`).
- Errores: `ErrorTypes` + `UsersErrorCode` (constante nueva, nunca renombrar) + factory en `ApiException` + fila en `ApiExceptionCodeTest.cases()`. Anti-enumeración: token ausente, inválido, vencido o ajeno responden igual. Logs: nunca el valor de la cookie ni su hash.
- Consumo single-use dentro de `@Transactional` ⇒ `OnRollback.run(...)` (DEC-47) para deshacer rotación o alta si la transacción falla.
- Comentarios `// DEC-56`; Javadoc en todo miembro (Checkstyle), líneas ≤ 140, `@SuppressWarnings("PMD.CommentSize")` con motivo cuando haga falta.

## 5. Frontend (`2026-PIV-TPI-FE`, tarea #9792)

- **Contrato**: `Verify2faRequest.rememberDevice?` (viaja como `remember_device` por el `case-converter`), `LoginRequest.forceChallenge?`, `LoginChallengeResponse.rememberDeviceAllowed` (y en `PendingChallenge` de `LoginFlowState`), `SessionResponse.trustedDevice?`. `AuthService.login()` (`auth.service.ts:76`) devuelve desafío **o** sesión; con sesión: `adoptSession` y navegar a `returnUrl ?? '/dashboard'` (precedente `google-login.component.ts:56-60`). Ajustar `login-page.component.ts:99-110`.
- **`forceChallenge: true`** en `user-delete-dialog.component.ts:98` (único otro llamador de `API.login`) y en el flujo de código de emergencia. Actualizar specs: `auth.service.wire.spec.ts:32`, `login-page.component.spec.ts:40`, `login-page.google.spec.ts:20`.
- **`verify-2fa-page`**: `GenericCheckbox` (label + `description` sobre equipos compartidos), destildado por defecto, **antes del input del código** (el valor se lee en `submit()`, `:229-239`, por el auto-envío). **Solo se muestra si `rememberDeviceAllowed`; con la función apagada no hay checkbox** (y el backend igualmente ignora `remember`). Visible en email, TOTP y recovery. Si se pidió recordar y la respuesta trae `trustedDevice=false` (el admin la apagó entre el login y la verificación, o el código era de emergencia), se muestra un aviso en la propia pantalla (`auth.verify.rememberDeviceNotSaved`: "No se pudo recordar este dispositivo") y se continúa al destino.
- **Perfil** (pestaña `security`, tras `<app-totp-panel />`, `profile-page.component.html:217`; no sumar lógica al page de ~830 líneas): `ui/trusted-devices-card` (presentacional, OnPush) + `trusted-devices-panel` (contenedor) + `data-access/trusted-devices.api.ts` (`HttpGenericService`, como `ActiveSessionsService`).
  - Lista corta embebida en una `GenericCard` (no es una "list page"; justificar con `ui-review: <motivo>` por UI-070). `GenericBadge tone="success"` para "Este dispositivo", `GenericEmptyState`, `formatRelative` + `<time [title]>`.
  - Revocar = modal permitido (`overlays-and-disclosure/SKILL.md:27`): `GenericModal size="sm"`, botón `ghost` con `cdkFocusInitial` y `danger` con verbo, host con `OverlayFocusDirective`, nombre del dispositivo en el cuerpo, foco al título. Texto "Revocar", no "Cerrar".
  - **Revocar uno** y **Revocar todos** (botón secundario, deshabilitado si la lista está vacía) piden **confirmación previa** con modal (cuerpo: se pedirá el segundo factor en el próximo login; en "todos", cuántos se quitan y que incluye este equipo) y **confirman después con un toast** de éxito (`aria-live`).
  - Subtítulo "Máximo N"; si `maxDevices === 0`, aviso "desactivado por el administrador"; si `trimmed > 0`, `GenericCallout` informativo en la pantalla ("Se quitaron {{ count }} dispositivos antiguos porque el máximo ahora es {{ max }}").
- **Endpoints** en `core/config/api.config.ts` (`API.trustedDevices`, `API.trustedDevice(id)`): sin hosts hardcodeados.
- **Errores**: slug `trusted-device-not-found` en `ErrorTypeSlug` e `INLINE_HANDLED`; mapa `ERROR_KEYS` del panel + `profile.trustedDevices.errors.*` y `…unknown` (no hace falta `errors.byType`). Falla la carga ⇒ `GenericCallout danger` con "Reintentar" (`reload()`); falla revocar ⇒ toast de error y lista intacta; 404 al revocar ⇒ recargar y avisar que ya no estaba.
- **i18n**: es/en espejados (`dictionaries.spec.ts`; no hay pt), voseo rioplatense en es, claves en inglés camelCase: `auth.verify.rememberDevice{Label,Hint,NotSaved}`, `profile.trustedDevices.*`; interpolación `{{ date }}`/`{{ max }}`/`{{ count }}`. Specs con `provideSpanishI18n()`.
- **Estilo y harness**: solo tokens (`--tpi-*`/`--space-*`), sin `::ng-deep` ni HTML nativo, `readonly`, `OnPush`, `inject()`, 4 kB máx. por stylesheet, `prefers-reduced-motion`, WCAG 2.2 AA (teclado, `aria-describedby`, `aria-live`).
- **Mock**: `mock-server/trusted-devices-api.mjs` (patrón `registerAiConsumptionMock`) + cambios en login/verify de `server.mjs` (cookie `fu_td_<id>`, `remember_device`, `force_challenge`, `remember_device_allowed`). `npm run mock:auth` con `/api/users` → `:8001` solo en local.

## 6. Casos de error y bordes (todos con test)

**Login con la cookie**
| Caso | Comportamiento |
|---|---|
| Cookie ausente | 2FA normal |
| Mal formada (largo/charset) | Se trata como ausente y se borra, **sin consultar Redis** |
| Desconocida, vencida, descartada o revocada | 2FA y se borra la cookie |
| Cookie de **otro usuario** (otro nombre `fu_td_<id>`) | Ni se lee: cada usuario solo mira la suya |
| Cookie propia con un token de otro usuario (manipulada) | Se ignora: 2FA, sin revocar ni borrar al otro |
| Mismo usuario, **SO distinto** | 2FA, sin revocar ni rotar |
| Token ya rotado, fuera de gracia | Robo: `revokeAll` + evento + borrar cookie + 2FA |
| Token ya rotado, dentro de gracia (10 s) | 2FA, sin revocar |
| Índice de token sin registro de dispositivo | Desconocida; limpieza perezosa |
| `tokenIssuedAt <= revoked_at` | Inválida |
| Fuera del ranking del tope | Se descarta y se pide 2FA |
| **Contraseña incorrecta** con cookie válida | 401 normal; el token no se consulta ni se rota |
| Cuenta `PENDING_EMAIL` / login rate-limited | 403 / 429 como hoy, antes de evaluar la cookie |
| `force_challenge=true` | Ignora la cookie (no rota, no borra), manda el código, consume budget `2fa` |
| Tope = 0 | Ignora la cookie; `remember_device_allowed=false` |
| Redis falla en la consulta | **Fail-closed**: log warn y 2FA normal |
| Falla la transacción tras rotar | `OnRollback` deshace la rotación; si el undo falla, error en log |
| Dos logins simultáneos con el mismo token | Uno `Rotated`, el otro `GraceReplay` ⇒ 2FA sin revocar |
| Respuesta perdida tras rotar, reintento fuera de gracia | Falso positivo de robo (se revocan los del usuario): **riesgo aceptado** |
| Cuenta `PENDING_COURSE` / login con Google | PENDING_COURSE entra igual; Google no usa la cookie |

**Alta (`/2fa/verify`)**
| Caso | Comportamiento |
|---|---|
| `remember` ausente o false | Sin cookie |
| `remember` con código `EM-…` o con tope 0 | Se ignora en silencio; la respuesta trae `trusted_device:false` |
| Cookie válida del mismo usuario | Se rota en el lugar, sin duplicar |
| Cookie de otro usuario en el mismo navegador | No se toca: se agrega la propia; ambos quedan de confianza |
| Tope alcanzado | Se descartan los de uso menos reciente hasta `tope-1`; evento por cada uno |
| Redis falla al registrar | El login **sigue** sin cookie; log warn |
| Falla la transacción (outbox) | `OnRollback` borra el dispositivo recién creado |
| Código inválido o desafío vencido | Errores actuales; no se registra nada |

**Lista y revocación**
| Caso | Comportamiento |
|---|---|
| Sin sesión / principal de servicio | 401 de la cadena actual / 403 `requirePerson` (nunca 401) |
| `{id}` mal formado, inexistente, ajeno o vencido | 404 `trusted-device-not-found`, uniforme |
| Revocar el dispositivo actual | 204 y se borra la cookie |
| Revocar todos | 204; se quitan todos los del usuario (incluido el actual y su cookie); sin dispositivos también 204 |
| Revocar durante un login simultáneo | Lua atómico; el login posterior ve `Unknown` ⇒ 2FA |
| Cambio/reset de contraseña, `deactivate`, `changeRole`, `revokeTerms` | `revokeAll` + `revoked_at` del usuario afectado |
| Dos usuarios en el mismo navegador | Cada uno lista y revoca solo lo suyo; no se afectan entre sí |
| Logout | La cookie **no** se borra; el siguiente login con contraseña entra directo |

**Tope configurable**
| Caso | Comportamiento |
|---|---|
| Backoffice caído, valor inválido o nunca leído | Último bueno / default 5; nunca rompe |
| Hint de Kafka falsificado | Solo dispara una lectura autenticada |
| Tope bajado (5→2) | Rige de inmediato: se conservan los de uso más reciente; el resto se descarta al próximo login con la cookie, al listar o al registrar; el dispositivo en uso sobrevive |
| Tope en 0 / subido | 0: no se honra ni se registra y se purga (no revive); subido: sin efecto |
| Usuario con más dispositivos que el tope y sin actividad | Los que exceden no se honran; se descartan cuando entra, lista o registra |
| Valor fuera de `[0, 10]` | Se descarta; además el techo duro de Redis (10) sigue vigente |

**Frontend**
| Caso | Comportamiento |
|---|---|
| Respuesta de login con forma inesperada | `challengeId` ⇒ desafío; `expiresIn` ⇒ sesión; si no, error genérico inline |
| Función apagada (`rememberDeviceAllowed=false`) | No se muestra el checkbox; no hay otra forma de confiar un dispositivo (tampoco desde `/profile`) |
| El admin apaga la función entre el login y la verificación | El backend ignora `remember`, el login termina bien y el front avisa "No se pudo recordar este dispositivo" |
| Usuario tipea el código antes de tildar | Se envía destildado (hint visible) |
| Navegador bloquea cookies | Siempre 2FA, sin error |
| Lista cargando / vacía / con error | Spinner con `aria-busy` / `GenericEmptyState` / callout con Reintentar |
| Flujos de step-up (baja de ADMIN, emergencia) | Mandan `forceChallenge` (test de regresión) |

## 7. Criterios abiertos

| # | Abierto | Dueño | Cierre |
|---|---|---|---|
| O1 | Aprobación de la política (#9790: "política escrita y aprobada") | Equipo G07 | `SPEC-trusted-devices.md` + DEC-56; la aprobación es requisito de merge, no de empezar |
| O2 | Número y alta del PAR (PAR-21 suspendido, PAR-25 candidato; no asumir PAR-27) | G06 | Issue I-1; mientras tanto rige el default 5 |
| O3 | El contrato de Backoffice (§6.1) pide que los consumidores no hardcodeen un valor por defecto; el 5 local de arranque en frío lo contradice (PAR-26 ya tiene precedente de semilla) | Equipo | Documentar como valor de arranque = default de Backoffice; confirmar en I-1 |
| O4 | **CA3 de la US dice "auditado y avisado"** y por decisión del equipo no se avisa por mail ni notificación | Equipo + PO | Editar el criterio en Taiga a "queda auditado" (solo G07 Sprint 3, **con confirmación**); documentar en DEC-56 |
| O5 | Puntos: Taiga tiene 5 | Equipo | Revisar en refinamiento con el alcance real (back + front + parámetro) |
| O6 | Dependencias "C11, A1" de la US: no están definidas en ningún doc | Equipo | Preguntar al equipo (no bloquea) |
| O7 | Taiga: criterio de #9792 y criterios nuevos en la HU (tope, revocar todos, replay, step-up) | Nosotros | Comentar/editar solo en G07 Sprint 3, **con confirmación**; no mover estados |
| O8 | Skill Hub (`marketplace-utn.tech`): el catálogo exige API key (la API responde 401) y en esta sesión el MCP `skillhub` no está conectado | Persona | Conectar el MCP con tu clave (config en el `CLAUDE.md` del FE) en la sesión de ejecución, o pasarme el contenido; buscar `snake-case-wire-java`, `contratos-kafka` v8, `users-service-http-contract`, `users-service-kafka-contract`, `backoffice-global-parameters-contract` |
| O9 | Ayuda contextual "i" (skill `help-hint`) | Persona | Opcional, requiere textos aprobados por una persona. No incluida |
| O10 | Revierte una decisión previa de producto (2FA obligatorio en cada login) | Equipo | DEC-56 explícito |
| O11 | Falso positivo de robo por respuesta perdida | — | Riesgo aceptado y documentado |
| O12 | Tres parsers de User-Agent con etiquetas distintas | Nosotros | Issue I-3; esta feature usa uno solo |
| O13 | Impeccable no instalado (`npx impeccable install`) | Persona | Pedir confirmación antes de instalar |
| O14 | UI kit 0.9.0 instalado vs ^0.10.0 | Nosotros | `npm run auth` (requiere `gh` autenticado); no commitear `package-lock.json` (archivo protegido en CI) |
| O15 | `proxy.conf.json` del FE tiene un cambio local temporal ("No commitear así") | Persona | Trabajar en worktree limpio; no incluirlo en commits |

## 8. Ramas, entorno y orden de ejecución

1. **Traer `develop` antes de crear ramas**: en cada repo (`tpi-users`, `2026-PIV-TPI-FE`; `tpi-api-gateway` solo si se toca) hacer `git fetch origin` y avanzar `develop` solo en fast-forward (`git fetch origin develop:develop`, o `git merge --ff-only origin/develop` si es la rama activa). Verificar que `develop` contiene `f047e61e` (sesiones concurrentes) y `a523b981` (cookies). Si hay divergencia se informa; no se reescribe historia.
2. **Ramas** `feature/trusted-devices` desde ese `develop`, en **worktrees nuevos** (los árboles actuales tienen trabajo en curso: la rama activa de `tpi-users` cambió entre inspecciones y el FE tiene `proxy.conf.json` modificado).
3. **Issues** (con confirmación): primero el de la feature en `tpi-users` (la plantilla de PR exige un issue abierto relacionado), luego I-1.
4. **Entorno**: FE `npm run auth` (kit 0.10.0). BE `./scripts/gen-dev-keys.sh`, `TOTP_ENCRYPTION_KEY` y Docker. Sesión con MCP de Skill Hub (O8). Leer `AGENTS.md`, `docs/design/SKILL.md` y las skills `accessibility`, `nielsen-heuristics`, `overlays-and-disclosure`, `ui-review` del FE.
5. **Documentación primero** (#9790): `docs/SPEC-trusted-devices.md` (estructura de `SPEC-secondary-email-and-google.md`); DEC-56 en `SPEC-users-service.md` (§11 claves Redis, §12.2, §14 endpoints, §18.0, §19 DoD); `SPEC-totp-second-factor.md:227`; `KAFKA-EVENT-CONTRACTS.md` (los 3 eventos de auditoría y el contrato consumido `GLOBAL_CONFIGURATION_CHANGED`/PAR, hoy sin documentar); copia de este plan en `docs/plans/2026-10-19-trusted-devices.md`. `SPEC-api-gateway.md:1744` en su repo, PR aparte.
6. **Contrato congelado ⇒ backend y frontend en paralelo** (dos sesiones, un worktree cada una; el FE avanza contra el mock).
7. Backend: store + Lua → cookie service → provider del tope (refactor cubierto por tests) → `TrustedDeviceService` → login/verify → endpoints → hook en `deleteSession` → eventos de auditoría → tests.
8. Frontend: modelos/API → `AuthService`/login → checkbox → panel de perfil → modales → i18n → mock → tests.
9. Integración con `tpi-system-compose` (esperar ~4 s por la caché de sesión del gateway) y verificación manual.
10. Taiga (con confirmación): comentar el plan en #9790/#9791/#9792, ajustar textos y CA3; **no mover estados**.

## 9. Verificación y gates

**Backend**: durante el desarrollo `mvn checkstyle:checkstyle` y `mvn pmd:pmd`; al final `mvn -q clean verify` (Checkstyle, PMD, ArchUnit, tests e ITs; el PR a `develop` no corre CI de verify, el gate es local). Tests:
- Unit: `TrustedDeviceServiceTest`, `TrustedDeviceLimitProviderTest`, cliente/listener generalizados (tope bajado/subido/0 con ranking por último uso: el dispositivo en uso sobrevive, `trimmed`, no revive al subir; valores fuera de `[0, 10]`).
- IT (`AbstractIntegrationTest`, emails únicos con `UUID`, sin `@Transactional`): `RedisTrustedDeviceStoreIT` (Lua, concurrencia, undo, techo duro) y `TrustedDeviceIT` con `HttpClient` real (patrón `SessionCookieIT`): atributos de cookie (`Path=/api/users/;`, SameSite=Strict, HttpOnly); dos usuarios en el mismo cookie jar; logout conserva la cookie; vencimiento con `MutableClock`; replay; revocaciones; `force_challenge`; cookie manipulada; tope; `EM-`; propiedad en lista/borrado; revocar todos (incluye el actual, idempotente); anti-enumeración; que el valor no aparezca en logs; eventos de auditoría en el outbox.
- Gobernanza: `ArchitectureTest`, `ApiExceptionCodeTest`, `UsersErrorCodeTest`, `SnakeCaseContractTest`, `OpenApiIT`.

**Frontend**: durante el desarrollo `npm run check:fast`; antes de pedir revisión `git fetch origin` + `npm run ui:review:pr` (responder H-01…H-10 en el PR), `/impeccable audit` (O13) y revisión manual con teclado, lector de pantalla, zoom 200 % y 320 px; gate completo `npm run verify` (lint:all, check:commits, test:ui-review, test) en primer plano; **no** `ng build` local. El pre-push repite `verify` y publica `local-verify`. Specs: `auth.service.wire.spec` (`remember_device`, `force_challenge`, unión de login), `verify-2fa-page` (checkbox, `trustedDevice=false`), `login-page`, `trusted-devices.api.spec`, card/panel (revocar uno y todos con confirmación), `dictionaries.spec`, regresión de `user-delete-dialog`.

**Manual** (compose + Browser pane; no hay e2e): login → 2FA tildando "Recordar" → logout → login con contraseña entra directo → segundo usuario en el mismo navegador → revocar en `/profile` (con confirmación) → vuelve a pedir 2FA → bajar el tope y comprobar el descarte → apagar la función (0) y comprobar que no aparece el checkbox → cambiar la contraseña revoca → baja de ADMIN con dispositivo confiable sigue pidiendo código → las cuatro cookies atraviesan el gateway.

**PRs**: Draft contra `develop`, plantilla completa con issue enlazado y capturas, commits en inglés (Conventional, scope `auth`/`users`) sin trailers de atribución. En el FE no tocar archivos protegidos (`package.json`, `angular.json`, `eslint.config.*`, `.github/*`, `.husky/*`).

## Apéndice A — Borradores de issues (NO subir sin confirmación; sin líneas de atribución)

Formato de la casa: título `Pedido: …` o `[HU-…] …`; secciones Contexto / Lo que pedimos / Criterios de aceptación / Referencias; Taiga en Referencias. Modelo: tpi-backoffice #181.

**I-0 · `2026-P4-BE/tpi-users` — `[HU-9766] Dispositivos de confianza con tope configurable`**
- Contexto: US [G07] Dispositivo de confianza (Taiga 9766; tareas 9790/9791/9792). Permite saltear el 2FA en equipos confiables, con rotación y detección de reuso.
- Lo que pedimos: implementar según `docs/SPEC-trusted-devices.md` (DEC-56).
- Criterios: CA1 marcar (al verificar el 2FA) y quitar (uno o todos, con confirmación); CA2 vence a los 10 días y se revoca al cambiar la contraseña; CA3 alta y baja auditadas (sin aviso por mail ni notificación, por decisión del equipo); la baja de ADMIN y el código de emergencia siguen exigiendo 2FA en vivo.
- Referencias: Taiga 9766, 9790, 9791, 9792; I-1.

**I-1 · `2026-P4-BE/tpi-backoffice` — `Pedido: registrar el parámetro "máximo de dispositivos de confianza" (Tema 01)`**
- Contexto: Users necesita que el ADMIN configure cuántos dispositivos de confianza puede tener cada usuario (HU 9766). Users ya consume PAR-16/17/24/26.
- Contrato de intercambio (Users solo **lee**; no escribe parámetros):
  - Lectura: `GET /api/backoffice/parameters/{key}` vía gateway con `X-Principal-Type: service`, `X-Service-Id: tema-01-usuarios`, `X-Service-Scopes: MS,backoffice.parameters.read` y `X-Request-Id`. Respuesta 200: `{ "key": "PAR-nn", "value": 5, "version": 1 }` (`value` entero JSON; `5.0` se normaliza a `5`).
  - Errores: 404 con `ErrorApi` si la clave no existe; 401/403 sin identidad o scope.
  - Evento: `GLOBAL_CONFIGURATION_CHANGED` en `administration.events`, partition key `PAR-nn`, payload `{ param_key, value, version, old_value, new_value, changed_by, changed_at }`. Users lo usa solo como pista y vuelve a leer por REST.
  - Validación pedida: entero entre **0 y 10** (0 = función deshabilitada); texto, decimales reales, negativos o mayores a 10 ⇒ 400; cada cambio versiona y queda en el historial.
  - Qué hace Users con el valor: lo aplica de forma perezosa (al bajar recorta a los N dispositivos de uso más reciente; 0 deshabilita y purga); descarta valores fuera de rango y conserva el último válido; sin lectura previa rige 5 como valor de arranque.
- Lo que pedimos: 1) asignar la clave `PAR-nn` (PAR-21 suspendido y PAR-25 candidato figuran en `PARAMETROS.md`; confirmar cuál corresponde); 2) seed por migración Flyway versión 1 con su fila en `global_parameter_history` en la misma migración; 3) definición en `parameter_definition`: `INTEGER`, mínimo 0, máximo 10, default 5, owner `T01_USERS`, descripción "Máximo de dispositivos de confianza por usuario; 0 desactiva la función", con su regla de validación (`INTEGER_KEYS`/`ScalarRules` y V33); 4) publicar `GLOBAL_CONFIGURATION_CHANGED` como el resto; 5) versión estrictamente creciente; 6) actualizar `PARAMETROS.md` y la matriz de consumo; 7) confirmar que el valor local de arranque en frío en Users (5) es aceptable pese a §6.1 del contrato.
- Criterios: `GET /api/backoffice/parameters/{key}` devuelve `{key, value, version}` con entero 0–10; fuera de rango responde 400; cada cambio queda en el historial.
- Referencias: Taiga 9766; `backoffice-global-parameters-contract` §2.3, §3, §6; issue #181.

**I-2 · `2026-P4-BE/tpi-users` — `[Deuda] changeRole no exige step-up de 2FA`**
- Contexto: la baja de ADMIN exige contraseña y 2FA en vivo, pero `changeRole` (`RoleChangeRequest(role)`) no. Detectado al diseñar HU 9766.
- Lo que pedimos: decisión de producto y, si corresponde, exigir el mismo step-up. Criterios: definido y probado. Referencias: `UserController`, `UserService.changeRole`.

**I-3 · `2026-P4-BE/tpi-users` — `[Deuda] Unificar los parsers de User-Agent`**
- Contexto: hay tres (`UserAgentNormalizer`, el de `SessionManagementService` y el de la HU 9766) con etiquetas distintas ("Mac OS X" vs "macOS"). Lo que pedimos: un único parser compartido en `shared/`. Criterios: sesiones, historial de accesos y dispositivos de confianza muestran las mismas etiquetas.

**I-4 (opcional) · `2026-P4-BE/tpi-api-gateway` — `Test: varios Set-Cookie atraviesan el gateway`**
- Contexto: el login emite `fu_at`, `fu_rt`, `fu_did` y, con HU 9766, `fu_td_<id>`; ningún test del gateway fija que lleguen intactas. Lo que pedimos: un IT que verifique las cuatro cookies con su Path y atributos, y actualizar `SPEC-api-gateway.md:1744`.

## Apéndice B — Riesgos aceptados
- **Sin avisos al usuario**: si alguien con contraseña y 2FA confía un equipo, el dueño no recibe notificación. Mitigaciones: el usuario ve y revoca todo en `/profile`, cada alta y baja queda auditada, y cambiar la contraseña revoca todo.
- El parámetro depende de G06; mientras tanto rige el default 5.
- El refactor de `BackofficeParameterClient`/`GlobalParameterChangeListener` toca código de nuestro repo usado por el dominio institucional: se protege con sus tests existentes.
- Falso positivo de robo por respuesta perdida (fuera de la gracia de 10 s): se revocan los dispositivos del usuario y vuelve a pedirse el 2FA.

## Apéndice C — Cambios propuestos en Taiga (solo G07 Sprint 3; NO aplicar sin confirmación; no se mueven estados)

**Por qué sin aviso**: ya existe la alerta de inicio de sesión desde un dispositivo nuevo (US #9231), que cubre el momento de riesgo (para confiar un equipo hay que iniciar sesión desde él); un aviso propio dependería de plantillas de Notificaciones; y lo que protege (lista y revocación en `/profile`, revocación al cambiar la contraseña, auditoría de cada alta y baja) ya está. Los eventos de auditoría se publican igual, por lo que un aviso se puede sumar después sin rehacer el diseño.

**US #9766 — criterios** (se edita solo esa línea y se agregan las nuevas; el resto de la descripción queda igual):
- CA1: el usuario puede marcar (al verificar el segundo factor) y quitar un dispositivo de confianza, uno por uno o todos, con confirmación previa. *(ajuste de redacción)*
- CA2: un dispositivo de confianza vence a los 10 días sin uso y se revoca al cambiar la contraseña. *(sin cambios de fondo)*
- **CA3: marcar o quitar queda auditado.** *(se quita "y avisado")*
- CA4 (nuevo): el máximo de dispositivos de confianza por usuario lo define el administrador (mínimo 0 = deshabilitado, máximo 10, por defecto 5); al bajarlo se conservan los de uso más reciente.
- CA5 (nuevo): reutilizar un token de dispositivo ya usado revoca todos los dispositivos de confianza del usuario y exige el segundo factor.
- CA6 (nuevo): las acciones reforzadas (baja de ADMIN, código de emergencia) siguen exigiendo el segundo factor en vivo aunque el dispositivo sea de confianza.
- BDD (agregar): *Escenario 4 — Reuso de token*: dado un token de dispositivo ya usado, cuando alguien intenta reutilizarlo, entonces se revocan todos los dispositivos del usuario y se pide el segundo factor. *Escenario 5 — Función deshabilitada*: dado un máximo de 0, cuando el usuario inicia sesión, entonces no se ofrece recordar el dispositivo y se pide el segundo factor.

**Tarea #9791** — título: "Backend: registrar, vencer y revocar dispositivos de confianza, con auditoría"; criterio técnico: "Cada cambio queda auditado."
**Tarea #9792** — criterio técnico: "Se puede ver la lista y quitar dispositivos (uno o todos, con confirmación) desde el perfil; marcar se ofrece al verificar el segundo factor."
**Tarea #9790** — comentario con el enlace a `docs/SPEC-trusted-devices.md` cuando esté escrita (el criterio "política escrita y aprobada" queda igual).

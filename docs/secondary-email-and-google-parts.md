# Correo secundario y entrar con Google — dos partes

Un solo trabajo, partido en dos. Cada parte implementa la suya y no la otra. El comportamiento es el de `docs/SPEC-secondary-email-and-google.md` en `tpi-users` y en `2026-PIV-TPI-FE`, rama `feature/secondary-email-and-google`. Este archivo dice quién escribe qué.

Presupuesto de cada parte: **unas 4.300 líneas**. Si una se pasa, se borra lo que invadió a la otra y lo escribe el otro agente.

| | Parte 1 | Parte 2 |
|---|---:|---:|
| Código backend | 1.450 | 1.450 |
| Código frontend | 1.030 | 1.030 |
| Tests backend | 880 | 880 |
| Tests frontend | 800 | 800 |
| Documentación | 150 | 150 |
| **Total** | **4.310** | **4.310** |

Parte 1 es el respaldo: guardar el secundario, verificarlo, pedir ahí el código de acceso y el enlace de contraseña. Parte 2 es Google: vincular, entrar, y los avisos de que una cosa pisa a la otra. Las dos tienen backend, frontend, tests y un markdown.

## Cómo trabajar

- Base: `origin/develop` de `tpi-users` y de `2026-PIV-TPI-FE`, después de mergear `fix/duplicate-v92-migration`. No traer `feature/secondary-backup-email` ni otra rama donde esto ya empezó.
- Rama de integración: `feature/secondary-email-and-google`, desde `develop`. De ahí salen `feature/secondary-email-backup` (parte 1) y `feature/google-sign-in` (parte 2). Cada una hace PR a la de integración. Esa, a `develop`.
- Código, nombres, Javadoc, commits y Kafka, en inglés. Flujos, en español. `type` y textos de `problem+json`, en inglés. Pantallas, en español, por i18n.
- Records nuevos en snake_case, campo por campo con `@JsonProperty`. Sin estrategia global de Jackson. Kafka, Redis y JWT no se renombran.
- No correr `javadoc` ni `mvn javadoc`. No agregar JaCoCo. Cada caso de Pruebas tiene su test.
- Frontend: si esto contradice `AGENTS.md` o `CLAUDE.md`, mandan esos archivos. Antes de un template, estilo o componente de presentación, leer `docs/design/SKILL.md`. `npm run lint:all` tiene que pasar.
- La card no llama al backend. `input()` y `output()`. `OnPush`. Signals. Sin `BehaviorSubject` para la pantalla. HTTP en la página o en el servicio. El interceptor pasa el body a snake_case y la respuesta a camelCase.
- Textos con el pipe `t` o `I18nPort`. Claves en `es.json` y `en.json`. Specs de UI con `provideFakeI18n()`.
- Controles de `@2026-p4-fe/ui`. Confirmación con `GenericModal`. Pantalla vacía con `GenericEmptyState`. CSS con `--tpi-*`. Sin Tailwind ni clases globales nuevas.
- Errores de una acción: toast. Un 429 incluye `retryAfterSeconds`. Un aviso de que una acción pisa a la otra es un modal. `code_required` no recarga el perfil ni muestra éxito. El perfil se recarga, con toast de éxito, solo cuando el cambio ya quedó guardado.
- Los `type` propios van a `INLINE_HANDLED` y a `ErrorTypeSlug`, salvo `pending-account` (el interceptor ya abre `/account-pending`) e `invalid-link` (ya está). El toast lo arma la pantalla. `invalid-link` se escribe en la página, sin toast.

## Lo que las dos respetan

La cuenta es el correo institucional. Google no crea cuentas. El secundario no sirve para entrar ni para buscar la cuenta. No hay interruptor de buzón. No crear `prefer_secondary_channel`.

Se puede tener solo Google, solo secundario, los dos o ninguno. Si los dos están, `secondary_email` y `google_email` son el mismo. Tener solo uno deja la otra columna en null.

Quitar el secundario no desvincula Google. Desvincular Google no borra el secundario. Cargar un secundario no escribe `google_sub`, aunque sea un Gmail. Entrar con Google no envía código.

## Archivos compartidos

Cada parte solo agrega lo suyo. No se reescribe el método del otro. Si una parte escribió archivos de la otra, se borran.

| Archivo | Parte 1 | Parte 2 |
|---|---|---|
| Migración | la suya, solo columnas del secundario | la suya, solo columnas de Google y los checks |
| `User` | `replaceSecondaryEmail`, `markSecondaryEmailVerified`, `clearSecondaryEmail` | `linkGoogle`, `unlinkGoogle`, `moveGoogleEmail`, `updateGoogleEmail` |
| `UserMeResponse` | `secondary_email`, `secondary_email_verified` | `google_linked`, `google_email` |
| `ErrorTypes` | los de la parte 1 | los de la parte 2 |
| `AuthService` / `AuthController` | el código de acceso y su alternate | el ingreso con Google |
| `PasswordService` | el reset al secundario | no se toca |
| `SecondaryEmailService` | alta, confirmación, baja y reenvío, sin ramas de Google | agrega el flag de desvincular y el caso del mismo `google_email` |
| `profile-page` | no la arma | monta las dos cards |
| `es.json` / `en.json` | claves `secondaryEmail` | claves `googleAccount` |
| `KAFKA-EVENT-CONTRACTS.md` | sus dos mails | su mail y los tres eventos de dominio |

Migraciones: parte 1 usa el primer número libre. Parte 2 usa el siguiente. No comparten archivo. MySQL evalúa el check en cada UPDATE: las columnas que el check relaciona cambian en la misma escritura. Sin `saveAndFlush` entre medio.

# Parte 1 — Correo secundario de respaldo

No implementa el verifier de Google, ni `/me/google-link`, ni `/auth/google`, ni los modales de reemplazo y de desvínculo. Esos son de la parte 2.

## Backend

Migración sobre `users` y `users_audit`. El listener de auditoría copia las columnas mapeadas: si faltan en `users_audit`, el próximo update del perfil falla.

| Columna | Tipo | Notas |
|---|---|---|
| `secondary_email` | `VARCHAR(255) NULL` | minúsculas |
| `secondary_email_verified` | `BOOLEAN NOT NULL DEFAULT FALSE` | |
| `active_secondary_email` | generada | `IF(deleted_at IS NULL, secondary_email, NULL)` STORED, unique |

`users_audit` lleva las dos columnas reales, no la generada. El unique cubre verificado y sin verificar. La baja pone `deleted_at` y suelta el correo.

`SecondaryEmailDomainPolicy` rechaza el correo de la cuenta, un dominio institucional y sus subdominios. Lista propia, distinta de la de registro (así Gmail puede registrarse y seguir sirviendo de secundario): `SecondaryEmailProperties.institutionalDomains()`, property `users.secondary-email.institutional-domains` (variable `SECONDARY_EMAIL_INSTITUTIONAL_DOMAINS`, por defecto `frc.utn.edu.ar`; acepta subdominios). No sigue el parámetro del Backoffice: un dominio nuevo hay que sumarlo también a esa variable. `EmailMask`: `m****@gmail.com`, primera letra, asteriscos, dominio.

Errores nuevos:

| `type` | Cuándo | HTTP |
|---|---|---|
| `secondary-email-taken` | Ese correo es el secundario, verificado o no, de otra cuenta con `deleted_at` null | 409 |
| `institutional-email` | Dominio institucional o subdominio, o el correo de la cuenta. Para Google solo el dominio institucional: el correo de la cuenta se acepta y Google queda en el principal, sin ser el secundario | 400 |
| `secondary-already-verified` | Reenviar cuando ya está verificado | 409 |
| `secondary-not-found` | Reenviar o confirmar y no hay secundario guardado | 404 |
| `pending-mismatch` | El `email` del confirm no es el del intent. No se consume el código | 400 |
| `secondary-not-verified` | El alternate pide `SECONDARY` y no hay secundario verificado. No gasta el cupo de `2fa` | 409 |
| `invalid-link` | El enlace público está vencido, ya usado o no existe. El mismo de la activación. No crear otro | 400 |

Rutas privadas, con sesión y gates. Prefijo `${app.api.private-path}/me/secondary-email`.

`POST` body `{ "email" }`. Resultado `{ "result" }`. Sin `accept_google_unlink`: eso lo agrega la parte 2.

1. Normalizar. Rechazar institucional, el correo de la cuenta y un secundario ya guardado por otra cuenta activa. El rechazo es antes del mail.
2. Si es el secundario ya verificado: `result: unchanged`. No mandar nada.
3. Si es el mismo correo ya guardado y sin verificar: reenviar `EMAIL_SECONDARY_EMAIL_VERIFICATION`. `result: verification_resent`. No pedir otro código. No usa el intent.
4. Si no: guardar el intent con el correo pedido, publicar `EMAIL_SECONDARY_EMAIL_CHANGE_CODE` solo al institucional. `correo` es la dirección nueva, no el destinatario. El mail dice que alguien intenta agregar ese correo y que, si es la persona, use el código. `result: code_required`.

`POST .../confirm` body `{ "email", "code" }`.

- Email distinto del intent: `pending-mismatch`. El código sigue vivo.
- Código incorrecto: `invalid-code`.
- Código correcto: `OtpService.verify` lo consume antes de escribir. Si la transacción vuelve atrás, `OnRollback` lo guarda de nuevo con el TTL completo (`two-factor-ttl`). No se restaura el contador de intentos. `OtpService` no se modifica.
- En la misma transacción: soltar el anterior, guardar el nuevo sin verificar, publicar `EMAIL_SECONDARY_EMAIL_VERIFICATION` solo al correo nuevo (`firstNames`, `enlace`). El enlace abre `/secondary-email?token=...`. Borrar el intent.

`DELETE` borra el secundario y la verificación. No manda mail. Invalida el enlace, el código y el intent. No reinicia el contador de intentos.

`POST .../resend` solo con un secundario guardado y sin verificar. Invalida el enlace anterior y manda otro.

Confirmación pública: `POST ${app.api.public-path}/registration/secondary-email/confirm` body `{ "token" }`. Cae en `/api/users/public/registration/**`. El gateway no cambia. El GET no gasta el token. Uno vencido, usado o inexistente responde `invalid-link` y no marca verificado. Uno válido marca verificado. Si el unique choca, 409 `secondary-email-taken` y `OnRollback` restaura el token.

Códigos de 6 dígitos por `OtpService`, TTL `users.otp.two-factor-ttl` (hoy 5 minutos). Intentos: `users.otp.max-attempts`, igual que el login. Al agotarlos se borra el código. Pedir otro no reinicia el contador. Un código incorrecto, vencido o agotado responde `invalid-code` y no escribe la cuenta.

El enlace no es ese código. Es un token de un solo uso, 24 h, igual que la activación.

Cupo `secondary-activation`, por usuario, misma ventana y mismo máximo que `activation`, para pedir el código y reenviar el enlace. Claves Redis, distintas de `desafio:`: `secondary-change:{userId}`, `secondary-intent:{userId}`, `secondary-verify:{sha256}`. Un pedido nuevo del mismo usuario reemplaza el intent y el código. No reinicia los intentos fallidos. El código de secundario no invalida un código de login, ni al revés.

Un `DataIntegrityViolationException` del unique responde 409 `secondary-email-taken` y no deja la cuenta a medias.

### Código de acceso

`AuthService.login` no cambia el chequeo de contraseña ni de estado. El primer código sale siempre a `user.email`.

`LoginResponse` suma, sin renombrar `challenge_id` ni `message`:

- `masked_email`
- `channel`: `INSTITUTIONAL` en el login
- `alternate_available`: true solo con secundario verificado

Se guarda en el desafío el canal del último envío.

`POST ${app.api.public-path}/auth/2fa/alternate` body `{ "challenge_id", "channel" }`. `channel` es `INSTITUTIONAL` o `SECONDARY`.

- Sin desafío válido: `invalid-code`.
- `SECONDARY` sin secundario verificado: `secondary-not-verified`. No gasta el cupo de `2fa`.
- Con buzón válido: el código anterior deja de servir. El nuevo sale solo a ese buzón. Mismo vencimiento y mismo cupo `2fa`. Publicar `EMAIL_2FA`.
- Repetir el mismo `channel` vuelve a mandar a ese buzón. No salta al otro.
- Respuesta: `AlternateCodeResponse` con `masked_email`, `channel` y `alternate_available`. No reutiliza `LoginResponse`.

### Restablecer contraseña

`PasswordService.requestReset` no cambia. Sigue respondiendo igual exista o no la cuenta.

`POST ${app.api.public-path}/auth/password/reset/secondary` body `{ "email" }` con el institucional. Mismo cupo `reset`, contado antes de buscar.

- Con secundario verificado: el enlace sale solo ahí, con `EMAIL_RESET_PASSWORD`. Invalida un enlace institucional sin usar. 200: `sent: true`, `masked_email`.
- Sin secundario verificado, o cuenta inexistente: no se manda nada. 200: `sent: false`, sin máscara. La misma respuesta en los dos casos.
- Escribir el correo personal no encuentra la cuenta.

`/api/users/public/auth/**` ya es ruta pública y cara.

### Kafka y Javadoc

Bandeja de salida, en la misma transacción. Clave `userId`. No publicar tokens.

| Evento | Cuándo | Variables |
|---|---|---|
| `EMAIL_SECONDARY_EMAIL_CHANGE_CODE` | Código al institucional para guardar un secundario | `firstNames`, `code`, `correo` |
| `EMAIL_SECONDARY_EMAIL_VERIFICATION` | Hay que probar el buzón nuevo | `firstNames`, `enlace` |

`payload.to` del código es el institucional. El de la verificación es el correo nuevo. El contrato dice el sentido del mail, no el HTML. Si `tpi-notifications` no está en el alcance, no escribir ahí la plantilla: el evento igual se publica.

Javadoc en inglés, `@Operation` y `@ApiResponse` por status, nombrando el `type`, en cada método nuevo de controller. También en las clases y métodos públicos nuevos de servicio, política y máscara.

### Documentación

Crear `tpi-users/docs/flujos-correo-secundario.md`, en español, sin clases ni Redis. Tiene que contar que el secundario es un respaldo y no sirve para entrar, que el código al institucional va antes de guardar, que después falta el enlace al buzón nuevo, que el primero de acceso y el primero de restablecimiento salen al institucional, que el pedido al secundario nombra el buzón y repetirlo no salta al otro, y que el reset al secundario dice si se envió o si no hay alternativo.

### Pruebas de backend

Integración contra `AbstractIntegrationTest`. Nombres de método como en `origin/develop`.

- el código sale solo al institucional y el evento es `EMAIL_SECONDARY_EMAIL_CHANGE_CODE`; `correo` es la dirección nueva
- ese alta no llama a ningún método de Google
- código incorrecto no guarda nada
- agotar `max-attempts` borra el código, y pedir otro no reinicia el contador
- código correcto guarda sin verificar y publica `EMAIL_SECONDARY_EMAIL_VERIFICATION`
- el `email` del confirm, si no es el del intent, responde `pending-mismatch` y el código sigue
- el GET del enlace no gasta el token; el POST de uno válido marca verificado
- un token vencido, ya usado o inexistente responde `invalid-link`
- reenviar invalida el enlace anterior
- reenviar uno verificado responde `secondary-already-verified`
- reenviar sin secundario responde `secondary-not-found`
- el mismo correo ya verificado responde `unchanged` y no manda mail
- el mismo correo ya guardado y sin verificar reenvía el enlace y no pide otro código
- quitar borra el secundario e invalida código, intent y enlace
- un confirm posterior a ese DELETE no guarda nada
- dominio institucional, subdominio, el correo de la cuenta y un secundario ajeno se rechazan antes del mail
- el código de secundario no invalida un código de login vivo, ni al revés
- un pedido nuevo reemplaza el intent anterior
- el cupo `secondary-activation` responde 429
- si la base rechaza el unique al confirmar, la respuesta es 409 y el código se puede volver a usar
- login con secundario verificado manda el primer `EMAIL_2FA` al institucional, con `masked_email`, `channel: INSTITUTIONAL` y `alternate_available: true`
- pedir `SECONDARY` sin verificado no envía nada ni gasta el cupo de `2fa`
- pedir `SECONDARY` manda ahí; pedirlo de nuevo no vuelve al institucional; pedir `INSTITUTIONAL` sí vuelve
- `challenge_id` es la clave JSON del login, de `/2fa/verify` y del alternate
- el reset normal responde igual exista o no la cuenta
- el reset al secundario con verificado responde `sent: true` y el mail va solo ahí
- sin verificado, o con institucional inexistente, responde `sent: false` y no manda mail
- escribir el correo personal en cualquiera de los dos reset no encuentra la cuenta
- un envío al secundario invalida un enlace institucional sin usar

## Frontend

Card `secondary-email-card` en `features/profile/ui/`. La página de perfil no se arma acá: la card queda lista para que la parte 2 la monte.

Sin correo: **Agregar correo**. Con correo: dirección, estado, **Reemplazar** y **Quitar**. Los dos abren el mismo modal y primero piden el correo. Esta parte no muestra avisos de Google.

- `code_required`: en el mismo modal aparece el código que llegó al institucional. Al confirmar, el modal se cierra y se vuelve a leer el perfil. La card queda pendiente: badge pendiente y **Reenviar verificación**. El toast de éxito no dice que el buzón ya está verificado.
- `unchanged`: el modal dice que ese correo ya está verificado y que no se envió nada. No llama al confirm.
- `verification_resent`: el modal se cierra, la card sigue pendiente y un toast dice que se reenvió la verificación.
- Verificado: badge verificado, y un texto de que en el inicio de sesión se puede pedir ahí el código y el restablecimiento si no entra al institucional.
- **Quitar** pide confirmación. Al terminar, la card queda vacía.

Cargar un correo no marca Google como vinculado.

### Código de acceso

`verify-2fa-page` no llama al perfil. `PendingChallenge` suma `maskedEmail`, `channel` y `alternateAvailable`. Se borra `maskEmail` local. La máscara es la del backend. Cada alternate actualiza máscara y canal, y reinicia el contador de 5 minutos.

Si `alternateAvailable` es true, se ven **Enviar al secundario** y **Enviar al institucional**. Cada uno manda su canal. Pedir de nuevo el secundario vuelve a mandar `SECONDARY`. Si es false, no se ven. `secondary-not-verified` muestra el toast y no cambia la máscara.

### Restablecer contraseña

`forgot-password-page` no llama al perfil. El campo sigue siendo el institucional. El envío que ya existe va al institucional. **Enviar al secundario** se ve siempre.

- `sent: true`: la pantalla muestra la dirección enmascarada
- `sent: false`: la pantalla dice que no hay un correo alternativo verificado y que hay que comunicarse con el soporte

Eso no es un toast. Un fallo HTTP sí.

### Enlace

`/secondary-email` en `auth.routes.ts`, junto a `activate` y `reset`, sin `guestGuard` ni `authGuard`. Sigue `activate-page`: abrir no confirma; un clic llama al confirm. Nunca desde `ngOnInit`. El éxito y el error quedan en la página. Un token inválido, vencido o ya usado es `invalid-link`, escrito en la página, sin toast.

### Errores de esta parte

| `type` | Título en `es.json` |
|---|---|
| `secondary-email-taken` | Ese correo ya está usado |
| `institutional-email` | Tiene que ser un correo personal |
| `secondary-not-verified` | No hay un correo secundario verificado |
| `secondary-already-verified` | Ese correo ya está verificado |
| `secondary-not-found` | No hay un correo secundario |
| `pending-mismatch` | El correo no coincide con el que pediste |
| `invalid-code` | El código no es válido |
| `too-many-attempts` | Esperá unos segundos y volvé a intentar |

### Pruebas de frontend

- la card vacía abre el modal de alta
- el modal pide el correo y, si el padre informa `code_required`, el código
- `unchanged` no muestra el código y escribe que ya está verificado
- `verification_resent` no muestra el código
- pendiente muestra el correo, el badge y **Reenviar verificación**
- verificado muestra el aviso del código y del restablecimiento
- quitar pide confirmación y emite solo la baja
- el confirm de un alta deja la card pendiente y el toast no dice que ya está verificado
- `code_required` no recarga el perfil ni muestra toast de éxito
- un error de acción no se dibuja en la card
- los botones se deshabilitan mientras `busy` es true
- la pantalla del código no llama al perfil y muestra la máscara del backend
- con `alternateAvailable` true se ven los dos pedidos y cada uno manda su canal
- cada respuesta reemplaza la máscara y el canal, y reinicia los 5 minutos
- pedir de nuevo el secundario manda `SECONDARY`
- con `alternateAvailable` false no se ven los pedidos
- `secondary-not-verified` muestra toast y no cambia la máscara
- restablecer no llama al perfil y el campo sigue siendo el institucional
- **Enviar al secundario** se ve aunque no se sepa si hay alternativo
- `sent: true` muestra la máscara en la pantalla; `sent: false` muestra el texto de soporte, sin toast
- un fallo HTTP de esa pantalla muestra toast
- `/secondary-email` no tiene guard y abrirla no llama al confirm
- un clic confirma el token; un `invalid-link` queda escrito en la página, sin toast
- las claves nuevas están en `es.json` y en `en.json`

# Parte 2 — Entrar con Google

No implementa el alta del secundario, el enlace público, el reset ni el alternate del código de acceso. Usa esas rutas, no las reescribe. En `SecondaryEmailService` solo agrega las ramas de Google.

## Backend

Migración siguiente a la de la parte 1.

| Columna | Tipo | Notas |
|---|---|---|
| `google_sub` | `VARCHAR(255) NULL` | el `sub` de Google |
| `google_email` | `VARCHAR(255) NULL` | el correo que informó Google |
| `active_google_sub` | generada | `IF(deleted_at IS NULL, google_sub, NULL)` STORED, unique |

`users_audit` lleva las dos columnas reales. Checks:

- `google_sub` y `google_email` están los dos o no está ninguno.
- Si `google_sub` y `secondary_email` tienen valor, `secondary_email = google_email`.

`linkGoogle(subject, email)` fija `google_sub`, `google_email` y `secondary_email = email`, verificado. Si había otro secundario, lo suelta. Todo en el mismo método. `unlinkGoogle()` borra `google_sub` y `google_email` y no toca el secundario. `moveGoogleEmail(email)` cambia `google_email` y `secondary_email` juntos y deja el secundario verificado. `updateGoogleEmail(email)` solo cambia `google_email`, y solo cuando el secundario es null. `google_linked` en la respuesta es true cuando hay `google_sub`. El `sub` no sale en la API.

`GoogleIdentity` es un record `subject`, `email`, `emailVerified`. `GoogleIdentityVerifier.verify(String credential)`. `NimbusGoogleIdentityVerifier` es la implementación real. Nimbus ya está en el `pom`. No agregar otra librería. Toma el `jwks_uri` de `https://accounts.google.com/.well-known/openid-configuration` con el soporte JWK de esa dependencia (`RemoteJWKSet` o el equivalente). Si esa clase no está, parar y avisarlo. No parsear certificados a mano.

Exige firma válida, `aud` igual a `users.google.client-id`, `exp` vigente, `email_verified` true, `sub` y `email`. `iss` puede ser `accounts.google.com` o `https://accounts.google.com`. El correo se recorta y pasa a minúsculas. Cachear las claves. Si el client id está vacío, el servicio igual arranca y las rutas de Google responden 503 `google-unavailable`. El resto no se toca. En tests, un fake. Nunca llamar a Google ni loguear el credential. Un token vale hasta su `exp`. No hay nonce. Un replay dentro de esa ventana se acepta.

Errores nuevos:

| `type` | Cuándo | HTTP |
|---|---|---|
| `replacement-required` | Falta aceptar el reemplazo del secundario | 409 |
| `google-unlink-required` | Falta aceptar que Google se desvincula | 409 |
| `google-already-linked` | La cuenta ya tiene Google | 409 |
| `google-subject-taken` | Ese `sub` está en otra cuenta activa, al pedir o al confirmar | 409 |
| `invalid-google-credential` | El token no verifica. En el vínculo y en el ingreso | 400 |
| `google-not-linked` | Ingreso con un Google sin vínculo. No buscar por correo | 401 |
| `google-not-linked` | DELETE cuando no hay vínculo | 404 |
| `google-email-unusable` | En el ingreso, el correo nuevo no se puede guardar. No entra y no escribe | 409 |
| `google-unavailable` | Falta `users.google.client-id` | 503 |

Cupo `google-link`, por usuario, misma ventana y mismo máximo que `activation`, para pedir el código de vínculo. Claves: `google-link-code:{userId}`, `google-link-intent:{userId}` con `sub`, correo y si el reemplazo fue aceptado. Mismo consumo de `OtpService` que la parte 1: se borra antes de escribir y `OnRollback` lo restaura con el TTL completo.

### Ramas que se agregan al secundario

`POST` del secundario acepta `accept_google_unlink`, opcional. El intent guarda el flag. Es true solo si Google está vinculado y el correo pedido es distinto de `google_email`. Si viene true y el correo es el mismo Gmail, el flag queda false.

Antes de mandar el código: si Google está vinculado, el correo nuevo es distinto de `google_email` y el flag no es true, responder `google-unlink-required`. No mandar código.

Al confirmar, si el flag es true: `unlinkGoogle()` y publicar `GOOGLE_ACCOUNT_UNLINKED`. El `email` del evento es el `google_email` que se borra, no el correo nuevo. Después el correo nuevo queda sin verificar. Si Google sigue vinculado y el correo es ese `google_email`, marcarlo verificado y no mandar el enlace.

### Vincular

`POST ${app.api.private-path}/me/google-link` body `{ "credential", "accept_replacement" }`.

1. Sin client id: `google-unavailable`.
2. Credential inválido: `invalid-google-credential`.
3. Cuenta `PENDING_EMAIL`: `pending-account`. No mandar código. Una baja no usa ese `type`.
4. Si ya tiene Google: `google-already-linked`.
5. Si el `sub` está en otra cuenta activa: `google-subject-taken`.
6. Correo institucional: `institutional-email`. Si es el secundario de otra cuenta activa, verificado o no: `secondary-email-taken`. No mandar código.
7. Si hay un secundario distinto y `accept_replacement` no es true: `replacement-required`. No mandar código.
8. Si no hay secundario, si es el mismo Gmail, o si aceptó el reemplazo: publicar `EMAIL_GOOGLE_LINK_CODE` solo al institucional. `correo` es el email de Google. El mail dice que alguien intenta vincular esa cuenta y que, si es la persona, use el código. `result: code_required`.

`POST .../google-link/confirm` body `{ "code" }`. Código correcto: `linkGoogle`, sin enlace al Gmail, publicar `GOOGLE_ACCOUNT_LINKED`. `replacedSecondaryEmail` es el correo soltado, o vacío si no había. Borrar el intent. Si otra cuenta tomó el `sub` o el correo: no guardar, 409 del `type` que corresponda.

`DELETE .../google-link` borra el vínculo, publica `GOOGLE_ACCOUNT_UNLINKED` con ese `google_email` y no toca el secundario. Sin vínculo: 404 `google-not-linked`.

### Entrar

`POST ${app.api.public-path}/auth/google` body `{ "credential" }`.

1. Sin client id: `google-unavailable`.
2. Credential inválido: `invalid-google-credential`. No entra al cupo `google-login`. Lo limita el gateway por IP.
3. Token válido: el cupo `google-login` es por `sub`, misma ventana y mismo máximo que los fallos de `login`. Se cuenta una vez por intento con token válido, antes de buscar la cuenta. `google-not-linked`, `pending-account` y `google-email-unusable` quedan contados. Solo al emitir la sesión se llama a `clearRateLimit`.
4. Buscar por `active_google_sub`. No buscar por correo. No crear usuario. No vincular.
5. Si no hay: 401 `google-not-linked`. Una cuenta dada de baja no aparece. La respuesta es la misma.
6. `PENDING_EMAIL`: `pending-account`, sin sesión.
7. `PENDING_COURSE` y `ACTIVE` entran, el mismo criterio que el login con contraseña después de una clave correcta. `recordLogin`, `recordLoginHistory` e `issueTokenPair`. Las mismas cookies que `/2fa/verify`. No publicar `EMAIL_2FA`.

Si el mismo `sub` trae otro correo y el secundario es el `google_email` anterior, `moveGoogleEmail`. Si el correo nuevo es institucional o ya es el secundario de otra cuenta, 409 `google-email-unusable`, sin entrar y sin publicar. Si el secundario es null y el correo sirve, `updateGoogleEmail`, sin crear un secundario. Si no sirve, el mismo 409, sin borrar el vínculo. Si la fila tuviera un secundario distinto de `google_email`, no entrar, no escribir y responder `google-email-unusable`. Publicar `GOOGLE_ACCOUNT_EMAIL_UPDATED` solo cuando el correo guardado cambió.

GitHub y Bitbucket se siguen vinculando sin estos códigos.

### Kafka, Javadoc y documentación

| Evento | Cuándo | Payload |
|---|---|---|
| `EMAIL_GOOGLE_LINK_CODE` | Código al institucional para vincular | variables `firstNames`, `code`, `correo` |
| `GOOGLE_ACCOUNT_LINKED` | El vínculo quedó guardado | `userId`, `googleSub`, `email`, `replacedSecondaryEmail` |
| `GOOGLE_ACCOUNT_UNLINKED` | Se borra el vínculo, por el DELETE o por el reemplazo del secundario | `userId`, `googleSub`, `email` |
| `GOOGLE_ACCOUNT_EMAIL_UPDATED` | El mismo `sub` cambió el correo guardado | `userId`, `googleSub`, `previousEmail`, `email` |

El `sub` va en los eventos de dominio, no en los mails. No publicar el credential. Javadoc igual que la parte 1.

Crear `tpi-users/docs/flujos-entrar-con-google.md`, en español, sin clases ni Redis. Tiene que contar que Google entra a la cuenta que ya existe y no pide código, que se puede tener una sola de las dos o las dos cuando son el mismo correo, que quitar una no borra la otra, que el aviso de desvincular aparece después de escribir el correo y solo si es distinto del de Google, que volver a poner el mismo Gmail no desvincula y no pide el enlace, que vincular con otro secundario pide aceptar el reemplazo, y que el mail del código dice qué cuenta de Google se quiere vincular.

### Pruebas de backend

- sin secundario, el código correcto deja el `sub`, el Gmail verificado como secundario, y publica `GOOGLE_ACCOUNT_LINKED` con `replacedSecondaryEmail` vacío
- el mismo Gmail ya secundario no se duplica y igual exige el código
- otro secundario sin `accept_replacement` no manda código
- con `accept_replacement` y código correcto, suelta el anterior y no se viola el check
- código incorrecto no guarda el vínculo ni publica el evento
- `sub` ajeno, correo institucional y secundario ajeno se rechazan
- credential inválido responde `invalid-google-credential` y no suma al cupo por `sub`
- `PENDING_EMAIL` no recibe el código de vínculo
- desvincular publica `GOOGLE_ACCOUNT_UNLINKED` y conserva el secundario
- DELETE sin vínculo responde 404 `google-not-linked`
- quitar el secundario con Google vinculado deja el `sub` y vacía el secundario
- un alta de secundario que es un Gmail no escribe `google_sub`
- volver a cargar ese mismo `google_email` lo deja verificado, sin mail de verificación y sin desvincular, también si el POST trae `accept_google_unlink: true`
- reemplazar por otro correo, sin `accept_google_unlink`, no manda código
- aceptarlo y poner el código correcto desvincula, publica el evento con el Gmail viejo y deja el correo nuevo sin verificar
- errar ese código deja Google vinculado
- entre el pedido y el confirm, si otra cuenta toma el `sub` o el correo, no se guarda y el status es 409
- sin client id, el vínculo y el ingreso responden `google-unavailable` y el login con contraseña sigue
- el cupo `google-link` responde 429
- el `correo` de `EMAIL_GOOGLE_LINK_CODE` es el email de Google y `payload.to` es el institucional
- entrar con Google vinculado emite la misma sesión que `/2fa/verify`, registra el acceso y no publica `EMAIL_2FA`
- entrar sin vínculo no crea usuario y no dice de quién es el correo
- `PENDING_EMAIL` vinculado no recibe sesión
- una cuenta dada de baja responde `google-not-linked`, no `pending-account`
- cambiar el correo del mismo `sub`, cuando el secundario era el espejo, lo mueve sin violar el check y publica `GOOGLE_ACCOUNT_EMAIL_UPDATED`
- si ese correo nuevo es institucional o el secundario de otra cuenta, responde `google-email-unusable`, no entra y no publica
- si el secundario estaba vacío y el correo nuevo sirve, actualiza `google_email` y no crea un secundario
- si no sirve, no entra y no borra el vínculo
- si la fila tuviera un secundario distinto, responde `google-email-unusable` y no escribe
- un ingreso correcto limpia el cupo `google-login`; los otros resultados con token válido suman; el credential inválido no
- dar de baja libera el `sub` y el secundario
- GitHub y Bitbucket se siguen vinculando sin estos códigos

## Frontend

La página de perfil monta las dos cards en la grilla que ya existe. No inventa otra.

### Card Entrar con Google

Sin vínculo: **Vincular Google**. El client id sale de `environment.googleClientId`, en `environment.ts` y `environment.production.ts`. El script `https://accounts.google.com/gsi/client` se carga desde el botón, no desde `index.html`.

La página lee el `email` de la credencial solo para el aviso. Verifica el token el backend. Si hay un secundario distinto de ese email, un modal avisa que ese respaldo se reemplaza. Cancelar no llama al backend. Aceptar envía la credencial con `acceptReplacement` en true. Si el secundario está vacío o ya es ese email, no hay aviso. Si el backend responde `replacement-required`, se abre el mismo modal.

Con `code_required`, en la misma card, **Vincular Google** se reemplaza por el texto de que el código llegó al institucional, un input de 6 dígitos, **Confirmar** y **Cancelar**. Confirmar emite solo el código. Cancelar vuelve al botón y no llama al confirm. El aviso de reemplazo, si estuvo, ya está cerrado. El perfil se recarga solo si el código es correcto, con un toast de que Google quedó vinculado. Las dos cards muestran ese correo. La del secundario dice que viene de Google.

Vinculada: el correo y **Desvincular**. Su modal es propio. Aceptar deja esta card sin vínculo y no toca la otra. Si el DELETE responde `google-not-linked`, el toast es «Google no está vinculado».

### Aviso en la card del secundario

La card ya existe por la parte 1. Acá se agrega el aviso, y no se abre antes de conocer el correo.

Con Google vinculado, si el correo escrito es distinto de `googleEmail`, no se llama al backend todavía. Un modal, distinto del de **Desvincular**, avisa que ese correo va a desvincular Google. Cancelar no llama. Aceptar envía el correo con `acceptGoogleUnlink` en true. Vale también con la card vacía. Si el backend responde `google-unlink-required`, se abre ese mismo aviso, sin toast.

Si el correo escrito es `googleEmail`, no hay aviso. Al confirmar el código queda verificado y no se ofrece reenviar. Volver a enviar el que ya está verificado da `unchanged`, sin aviso y sin código. Al confirmar un correo distinto, Google queda sin vínculo y el correo nuevo queda pendiente.

### Inicio de sesión

**Continuar con Google** está siempre, en un componente aparte. No va dentro del formulario de contraseña.

- Vinculado: entra y sigue el mismo camino que un código de acceso correcto. No abre la pantalla del código.
- Sin vínculo: toast de entrar con el institucional y vincular desde el perfil. No se crea una cuenta.
- Credential inválido, Google no disponible o `google-email-unusable`: toast. En el último caso no entra.
- `pending-account` termina en `/account-pending`, sin toast.

### Errores de esta parte

| `type` | Título en `es.json` |
|---|---|
| `replacement-required` | No se muestra: abre el aviso de reemplazo |
| `google-unlink-required` | No se muestra: abre el aviso de desvincular. No es el modal de **Desvincular** |
| `google-already-linked` | Google ya está vinculado |
| `google-subject-taken` | Esa cuenta de Google ya está usada |
| `invalid-google-credential` | No pudimos validar Google |
| `google-not-linked` en el ingreso | Entrá con tu correo institucional y vinculá Google desde el perfil |
| `google-not-linked` al desvincular | Google no está vinculado |
| `google-email-unusable` | Google informó un correo que no se puede usar |
| `google-unavailable` | Entrar con Google no está disponible |

Un `type` desconocido: «No pudimos completar la acción».

### Pruebas de frontend

- sin vínculo, la card muestra **Vincular Google** y no muestra un correo
- vinculada muestra el correo y **Desvincular**
- desvincular abre su modal y cancelar no emite
- aceptar desvincular emite y no toca datos del secundario
- si el secundario ya es el email de la credencial, no se abre el aviso de reemplazo
- si hay que aceptar un reemplazo, ese modal se abre y cancelar no emite la credencial
- `code_required` reemplaza el botón por el input, **Confirmar** y **Cancelar**
- cancelar ese paso no emite el código y vuelve a mostrar el botón
- confirmar emite el código
- el confirm correcto deja el mismo correo en las dos cards y muestra toast de éxito
- `code_required` no recarga el perfil ni muestra toast de éxito
- `replacement-required` abre el aviso y no muestra toast
- desvincular deja el secundario; `google-not-linked` en el DELETE muestra «Google no está vinculado»
- el aviso de desvincular el secundario no se abre antes de enviar el correo
- con Google vinculado, un correo distinto de `googleEmail` abre ese aviso y cancelar no emite el alta; vale con la card vacía y con **Reemplazar**
- ese aviso no es el modal de **Desvincular**
- aceptarlo emite el correo con la desvinculación aceptada
- cargar el mismo `googleEmail`, con el secundario vacío, no abre el aviso
- el confirm de ese `googleEmail` deja la card verificada y sin **Reenviar verificación**
- `google-unlink-required` abre ese aviso y no muestra toast
- un alta de secundario no marca Google como vinculado
- **Continuar con Google** se ve junto al formulario, en su componente
- un Google vinculado navega igual que el código correcto
- `google-not-linked` muestra el toast del institucional y no navega adentro
- `invalid-google-credential` y `google-unavailable` muestran su toast
- `google-email-unusable` muestra su toast y no abre la pantalla del código
- `pending-account` termina en `/account-pending` y esta página no muestra toast
- estos `type` están en `INLINE_HANDLED`
- las claves nuevas están en `es.json` y en `en.json`

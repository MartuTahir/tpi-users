# Backend — correo secundario y entrar con Google

Spec para el agente que implementa el backend. El frontend no entra. No correr `javadoc` ni `mvn javadoc`.

## Cómo trabajar

- Hacer `git fetch` y crear la rama nueva desde `origin/develop` de `tpi-users`. El nombre es `feature/` en inglés, kebab-case.
- `origin/develop` es la base. No traer código de `feature/secondary-backup-email` ni de otra rama donde esto ya se haya empezado.
- Migraciones: en `origin/develop` hay dos archivos `V92__...` (`V92__park_exhausted_outbox_events.sql` y `V92__service_client_token_types.sql`). La rama `fix/duplicate-v92-migration` lo arregla. Esperar a que ese fix esté mergeado, volver a hacer `git fetch`, y recién ahí usar el siguiente número libre.
- Código, nombres, Javadoc, commits y el contrato de Kafka, en inglés. El markdown de flujos, en español. Los `type` y los textos de `problem+json`, en inglés. El español de las pantallas lo resuelve el frontend.
- Los records nuevos van en snake_case, campo por campo con `@JsonProperty`. Sin estrategia global de Jackson. Kafka, Redis y JWT no se renombran.
- `LoginResponse` y `VerifyTwoFactorRequest` en `origin/develop` ya usan `challenge_id` con `@JsonProperty`. No tocar ese nombre. Los campos nuevos de `LoginResponse` también van en snake_case con `@JsonProperty`. Si `SnakeCaseContractTest` existe en la rama, los records nuevos tienen que pasarlo. Si no existe, no crearlo.
- Cada caso de la sección Pruebas tiene un test. No agregar JaCoCo. No implementar pantallas.

## Qué tiene que quedar verdadero

La cuenta sigue siendo el correo institucional. Google no crea cuentas. El secundario no sirve para entrar ni para buscar la cuenta.

Se puede tener solo Google, solo secundario, los dos, o ninguno. Si los dos están, `google_email` y `secondary_email` son el mismo correo. Tener solo uno es válido: la otra columna queda null.

- Vincular Google sin secundario, o con ese mismo Gmail, deja ese Gmail como secundario verificado.
- Vincular Google con otro secundario solo sigue si el cliente acepta el reemplazo. Al confirmar el código, el anterior se suelta y queda el Gmail.
- Quitar el secundario no desvincula Google.
- Desvincular Google no borra el secundario.
- Reemplazar el secundario por otro correo, con Google vinculado, solo sigue si el cliente acepta que Google se desvincula. Al confirmar el código, Google se va y el correo nuevo queda sin verificar.
- Volver a cargar el mismo `google_email`, con Google todavía vinculado, no desvincula Google. El código institucional alcanza: ese buzón ya lo demostró Google, queda verificado y no se manda el enlace.
- Cargar un secundario no escribe `google_sub`, aunque sea un Gmail.

No hay preferencia de buzón. No crear `prefer_secondary_channel`.

En el ingreso con contraseña el primer código sale siempre al institucional. Si el secundario está verificado, el cliente pide el otro buzón con un `channel` explícito. Repetir el mismo `channel` no lo cambia. Entrar con Google pide el segundo factor igual que la contraseña (etapa 6, paso 7): el código sale al institucional y, cuando el secundario verificado es el Gmail con el que se entró, no se ofrece ni se acepta ese buzón (`alternate_available: false`, y `SECONDARY` responde `invalid-code`), porque quien tiene esa cuenta de Google leería el segundo factor en la misma cuenta que fue el primero. Un secundario que no sea ese Gmail sí se ofrece.

Restablecer la contraseña sigue pidiendo el correo institucional. Un pedido aparte manda el enlace al secundario solo si está verificado. Esa ruta responde distinto cuando hay secundario y cuando no. Revela que el institucional existe y tiene secundario verificado, y puede invalidar un enlace de reset todavía no usado. Se acepta: la pantalla necesita los dos mensajes. El reset normal no cambia y sigue respondiendo igual exista o no la cuenta.

`secondary-email-taken` y `google-subject-taken` confirman que ese dato está en otra cuenta. Es decisión: son rutas con sesión y con cupo. `google-not-linked`, en el ingreso público, no busca por correo y no dice de quién es.

Un ID token de Google vale hasta su `exp`. No hay nonce. Un replay dentro de esa ventana se acepta.

## Etapa 1. Datos

Migración sobre `users` y `users_audit`. El listener de auditoría copia las columnas mapeadas de `users`: si faltan en `users_audit`, el próximo update del perfil falla.

En `users`:

| Columna | Tipo | Notas |
|---|---|---|
| `secondary_email` | `VARCHAR(255) NULL` | minúsculas |
| `secondary_email_verified` | `BOOLEAN NOT NULL DEFAULT FALSE` | |
| `google_sub` | `VARCHAR(255) NULL` | el `sub` de Google |
| `google_email` | `VARCHAR(255) NULL` | el correo que informó Google |
| `active_secondary_email` | generada | `IF(deleted_at IS NULL, secondary_email, NULL)` STORED, unique |
| `active_google_sub` | generada | `IF(deleted_at IS NULL, google_sub, NULL)` STORED, unique |

El unique del secundario cubre verificados y sin verificar. Un pendiente también ocupa el correo. La baja pone `deleted_at` y las columnas generadas sueltan el `sub` y el secundario.

Checks:

- `google_sub` y `google_email` están los dos o no está ninguno.
- Si `google_sub` y `secondary_email` tienen valor, `secondary_email = google_email`.

MySQL evalúa el check en cada UPDATE. Por eso las columnas que el check relaciona tienen que cambiar **en la misma escritura**: se modifican en la entidad y se guardan juntas. No hacer `saveAndFlush` ni flush intermedio entre un cambio y el otro.

`users_audit` lleva las cuatro columnas reales, no las generadas.

En `User`:

- `replaceSecondaryEmail(String email)` guarda el correo y deja `secondary_email_verified` en false.
- `markSecondaryEmailVerified()`
- `clearSecondaryEmail()` no toca Google.
- `linkGoogle(String subject, String email)` fija `google_sub`, `google_email` y `secondary_email = email`, verificado. Si había otro secundario, lo suelta. Todo en el mismo método.
- `unlinkGoogle()` borra `google_sub` y `google_email`. No toca el secundario.
- `moveGoogleEmail(String email)` cambia `google_email` y `secondary_email` a la vez y deja el secundario verificado. Es para el ingreso con Google cuando el secundario era el espejo.
- `updateGoogleEmail(String email)` solo cambia `google_email`. Se usa únicamente cuando el secundario es null.

El reemplazo del secundario que desvincula Google llama a `unlinkGoogle()` y a `replaceSecondaryEmail(...)` sobre la misma entidad, y se guarda una sola vez.

`UserMeResponse` suma `secondary_email`, `secondary_email_verified`, `google_linked`, `google_email`, con `@JsonProperty`. `google_linked` es true cuando hay `google_sub`. El `sub` no sale en la API.

## Etapa 2. Piezas comunes

Seguir `origin/develop`: records, `ApiException` + `ErrorTypes`, mail por `NotificationEventPublisher`, códigos con `OtpService`, cupos con `TokenStore.checkRateLimit`, restauración con `OnRollback` como `confirmReset`.

| Clase | Rol |
|---|---|
| `SecondaryEmailDomainPolicy` | Accepts any domain; rejects only a missing address and a backup equal to the main e-mail (`same-as-main-email`). |
| `EmailMask` | `m****@gmail.com`: primera letra, asteriscos, dominio. |
| `GoogleIdentity` | record `subject`, `email`, `emailVerified` |
| `GoogleIdentityVerifier` | `verify(String credential)` |
| `NimbusGoogleIdentityVerifier` | implementación real |
| `SecondaryEmailService` | alta, confirmación, baja y reenvío |
| `GoogleLinkService` | vínculo y desvínculo |
| `SecondaryEmailController` | rutas privadas del secundario |
| `SecondaryEmailConfirmationController` | confirmar el enlace público |
| `GoogleLinkController` | rutas privadas de Google |

El verifier usa Nimbus, que ya está en el `pom`. No agregar otra librería. Toma el `jwks_uri` de `https://accounts.google.com/.well-known/openid-configuration` con el soporte JWK de esa dependencia (`RemoteJWKSet` o el equivalente de la versión del pom). Si esa clase no está, parar y avisarlo. No parsear certificados a mano.

Exige firma válida, `aud` igual a `users.google.client-id`, `exp` vigente, `email_verified` true, `sub` y `email`. `iss` puede ser `accounts.google.com` o `https://accounts.google.com`. El correo se recorta y pasa a minúsculas. Cachear las claves. Si `users.google.client-id` está vacío, el servicio igual arranca. Las rutas de Google responden 503 `google-unavailable`. El resto no se toca. En tests, un fake. Nunca llamar a Google ni loguear el credential.

Los códigos de 6 dígitos pasan por `OtpService`. Viven `users.otp.two-factor-ttl`. Los intentos fallidos usan `users.otp.max-attempts`, la misma regla que el código de login: al agotarlos se borra el código, y pedir otro no reinicia el contador de intentos. Un código incorrecto, vencido o ya agotado responde `invalid-code` y no escribe la cuenta.

El enlace de verificación no es ese código. Es un token de un solo uso, 24 h, igual que la activación.

Cupos, misma ventana y mismo máximo que `activation`, con otra clave:

- `secondary-activation`, por usuario, para pedir el código del secundario y reenviar el enlace
- `google-link`, por usuario, para pedir el código de vínculo

Claves de Redis, distintas de `desafio:`:

- `secondary-change:{userId}` el código de 6 dígitos, vía `OtpService`
- `secondary-intent:{userId}` el correo pedido y si al confirmar hay que desvincular Google. No es la fila ya guardada. Desvincular queda en true solo si Google está vinculado y el correo pedido es distinto de `google_email`. `accept_google_unlink: true` con el mismo `google_email` deja ese flag en false.
- `secondary-verify:{sha256}` el enlace
- `google-link-code:{userId}` el código de 6 dígitos, vía `OtpService`
- `google-link-intent:{userId}` `sub`, correo y si el reemplazo fue aceptado

«Sin verificar» es la fila ya guardada. `secondary-intent` es lo que todavía espera el código institucional. El enlace de verificación solo se publica después de ese código, salvo el caso del mismo `google_email`, que no lleva enlace.

Un pedido nuevo del mismo usuario reemplaza el intent y el código anteriores. No reinicia los intentos fallidos.

**Cómo se consume el código.** `OtpService.verify` valida y borra el código y su contador de intentos antes de escribir la cuenta. Si la transacción vuelve atrás, `OnRollback` vuelve a guardar el código con el TTL completo (`two-factor-ttl`), igual que `confirmReset` hace con su token. No se restaura el contador de intentos. `OtpService` no se modifica.

Un `DataIntegrityViolationException` del unique responde 409 con `secondary-email-taken` o `google-subject-taken`, el que corresponda, y no deja la cuenta a medias.

`ErrorTypes`:

| `type` | Cuándo | HTTP |
|---|---|---|
| `replacement-required` | Falta aceptar el reemplazo del secundario | 409 |
| `google-unlink-required` | Falta aceptar que Google se desvincula | 409 |
| `google-already-linked` | La cuenta ya tiene Google | 409 |
| `google-subject-taken` | Ese `sub` está en otra cuenta con `deleted_at` null, al pedir o al confirmar | 409 |
| `secondary-email-taken` | Ese correo es el secundario, verificado o no, de otra cuenta con `deleted_at` null | 409 |
| `institutional-email` | Falta el correo | 400 |
| `same-as-main-email` | El secundario es igual al correo principal | 400 |
| `invalid-google-credential` | El token de Google no verifica. En el vínculo y en el ingreso | 400 |
| `google-not-linked` | Ingreso con un Google sin vínculo. No buscar por correo | 401 |
| `google-not-linked` | DELETE cuando no hay vínculo. No es un fallo de login | 404 |
| `secondary-not-verified` | El alternate pide `SECONDARY` y no hay secundario verificado. Ruta pública. No gasta el cupo de `2fa` | 409 |
| `secondary-already-verified` | Reenviar el enlace cuando ya está verificado | 409 |
| `secondary-not-found` | Reenviar o confirmar y no hay secundario guardado | 404 |
| `pending-mismatch` | El `email` del confirm no es el de `secondary-intent`. No se consume el código | 400 |
| `google-email-unusable` | En el ingreso, el correo nuevo del mismo `sub` es institucional o ya es el secundario de otra cuenta. No entra y no escribe. También si la fila tuviera un secundario distinto de `google_email` | 409 |
| `google-unavailable` | Falta `users.google.client-id` | 503 |
| `invalid-code` | Código incorrecto, vencido o con los intentos agotados. El mismo de `origin/develop` | 400 |
| `invalid-link` | El enlace público de verificación está vencido, ya usado o no existe. El mismo de la activación en `origin/develop`. No crear otro `type` | 400 |

## Etapa 3. Correo secundario

Rutas privadas, con la sesión y los gates. Prefijo `${app.api.private-path}/me/secondary-email`.

`POST` body `{ "email", "accept_google_unlink" }`. `accept_google_unlink` es opcional. Resultado `{ "result" }`.

1. Normalizar. Rechazar institucional, el correo de la cuenta, y un secundario ya guardado por otra cuenta activa, esté verificado o no. El rechazo es antes de mandar el código.
2. Si Google está vinculado y el correo nuevo es distinto de `google_email`, y `accept_google_unlink` no es true: `google-unlink-required`. No mandar código.
3. Si el correo es el secundario ya verificado: `result: unchanged`. No mandar nada.
4. Si es el mismo correo ya guardado y sin verificar: reenviar `EMAIL_SECONDARY_EMAIL_VERIFICATION`. `result: verification_resent`. No pedir otro código. Esto no usa `secondary-intent`.
5. Si no: guardar `secondary-intent`. El flag de desvincular es true solo cuando Google está vinculado y este correo es distinto de `google_email`. Publicar `EMAIL_SECONDARY_EMAIL_CHANGE_CODE` solo al institucional. `correo` es la dirección nueva, no el institucional. `result: code_required`.

`POST .../confirm` body `{ "email", "code" }`.

- Si `email` no es el del intent: `pending-mismatch`. El código sigue vivo.
- Código incorrecto: `invalid-code`.
- Código correcto: se consume con `OtpService.verify` antes de escribir, y `OnRollback` lo restaura con el TTL completo si la base lo rechaza. En una transacción:
  - si el flag del intent es true, `unlinkGoogle()` y publicar `GOOGLE_ACCOUNT_UNLINKED`. `email` del evento es el `google_email` que se borra, no el correo nuevo. Con el mismo `google_email` el flag es false: no se llama a `unlinkGoogle()` aunque el POST haya traído `accept_google_unlink: true`
  - soltar el secundario anterior
  - guardar el nuevo
  - si Google sigue vinculado y el correo es ese `google_email`, marcarlo verificado y no mandar enlace
  - si no, dejarlo sin verificar y publicar `EMAIL_SECONDARY_EMAIL_VERIFICATION` solo al correo nuevo. Variables: `firstNames`, `enlace`. El enlace abre `/secondary-email?token=...`
  - borrar el intent

`DELETE` borra el secundario y la verificación. No toca Google. No manda mail. Invalida el enlace, `secondary-change` y `secondary-intent`. No reinicia el contador de intentos.

`POST .../resend` solo si hay un secundario guardado y sin verificar. Invalida el enlace anterior y manda otro. Si está verificado: `secondary-already-verified`. Si no hay secundario: `secondary-not-found`.

Confirmación pública: `POST ${app.api.public-path}/registration/secondary-email/confirm` body `{ "token" }`. El GET no gasta el token. Un token vencido, ya usado o inexistente responde 400 `invalid-link` y no marca verificado. Al consumir uno válido, marcar verificado. Si en ese momento otra cuenta activa ya tiene ese correo verificado, no puede pasar: el unique ya lo impidió al guardarlo. Si igual choca, 409 `secondary-email-taken` y `OnRollback` restaura el token.

Esa ruta cae en `/api/users/public/registration/**`. El gateway no cambia.

## Etapa 4. Código de acceso y restablecimiento

`AuthService.login` no cambia el chequeo de contraseña ni de estado. El primer código sale siempre a `user.email`.

Ampliar `LoginResponse` sin renombrar lo que ya tiene (`challenge_id`, `message`). Campos nuevos, en snake_case con `@JsonProperty`:

- `masked_email`: el destino enmascarado con `EmailMask`
- `channel`: `INSTITUTIONAL` en el login
- `alternate_available`: true solo con secundario verificado

Guardar en el desafío el canal del último envío.

`POST ${app.api.public-path}/auth/2fa/alternate` body `{ "challenge_id", "channel" }`. `channel` es `INSTITUTIONAL` o `SECONDARY`. El `challenge_id` es el mismo nombre que usa `/2fa/verify`.

- Sin desafío válido: `invalid-code`.
- `SECONDARY` sin secundario verificado: `secondary-not-verified`. No gastar el cupo de `2fa`.
- `INSTITUTIONAL`, o `SECONDARY` con secundario verificado: el código anterior deja de servir. El nuevo sale solo a ese buzón. Mismo vencimiento y mismo cupo `2fa`. Publicar `EMAIL_2FA`.
- Mandar otra vez el mismo `channel` vuelve a mandar a ese buzón. No salta al otro.
- Respuesta: un record nuevo `AlternateCodeResponse` con `masked_email`, `channel` (el pedido) y `alternate_available`. No reutiliza `LoginResponse`, porque no devuelve `challenge_id` ni `message`.

`PasswordService.requestReset` no cambia.

`POST ${app.api.public-path}/auth/password/reset/secondary` body `{ "email" }` con el institucional.

- Mismo cupo `reset`, contado antes de buscar.
- Con secundario verificado: el enlace sale solo ahí, con `EMAIL_RESET_PASSWORD`. Invalida un enlace institucional sin usar. 200: `sent: true`, `masked_email`.
- Sin secundario verificado, o cuenta inexistente: no se manda nada. 200: `sent: false`, sin máscara. La misma respuesta en los dos casos.
- Escribir el correo personal no encuentra la cuenta.

`/api/users/public/auth/**` ya es ruta pública y cara.

## Etapa 5. Vincular Google

`POST ${app.api.private-path}/me/google-link` body `{ "credential", "accept_replacement" }`.

1. Sin client id: `google-unavailable`.
2. Credential inválido: `invalid-google-credential`.
3. Cuenta `PENDING_EMAIL`: `pending-account`. No mandar código. Una cuenta dada de baja no tiene sesión. No usar `pending-account` para la baja.
4. Si ya tiene Google: `google-already-linked`.
5. Si el `sub` está en otra cuenta con `deleted_at` null: `google-subject-taken`.
6. Si el correo es el principal o el secundario, verificado o no, de otra cuenta activa: `secondary-email-taken`. No mandar código. El correo principal de la propia cuenta se acepta: Google puede vincular el mismo Gmail.
7. Si hay un secundario distinto y `accept_replacement` no es true: `replacement-required`. No mandar código.
8. Si no hay secundario, si es el mismo Gmail, o si aceptó el reemplazo: publicar `EMAIL_GOOGLE_LINK_CODE` solo al institucional. `correo` es el email del token de Google, no el institucional. `result: code_required`.

`POST .../google-link/confirm` body `{ "code" }`. Código correcto, con el mismo orden de Redis y base que el secundario (consumo con `OtpService.verify` antes de escribir, restauración con `OnRollback`):

- `linkGoogle(sub, email)`: guarda `google_sub` y `google_email`, deja ese correo como secundario verificado y suelta el anterior, en una sola escritura
- no mandar enlace al Gmail
- publicar `GOOGLE_ACCOUNT_LINKED`. `replacedSecondaryEmail` es el correo soltado, o vacío si no había
- borrar el intent

Si el `sub` o el correo los tomó otra cuenta: no guardar, 409 `google-subject-taken` o `secondary-email-taken`.

`DELETE .../google-link` borra `google_sub` y `google_email`, publica `GOOGLE_ACCOUNT_UNLINKED` con ese `google_email`, y no toca el secundario. Si no había vínculo: 404 `google-not-linked`.

## Etapa 6. Entrar con Google

`POST ${app.api.public-path}/auth/google` body `{ "credential" }`.

1. Sin client id: `google-unavailable`.
2. Credential inválido: `invalid-google-credential`. No hay `sub`, así que no entra al cupo `google-login`. Lo limita el gateway por IP.
3. Token válido: el cupo `google-login` es por `sub`, misma ventana y mismo máximo que los fallos de `login`. `TokenStore.checkRateLimit` solo suma, así que se cuenta **una vez por intento con token válido, antes de buscar la cuenta**. Todo resultado que no pasa las comprobaciones de la cuenta (`google-not-linked`, `pending-account`, `google-email-unusable`) queda contado. `clearRateLimit` se llama cuando la cuenta las pasa, antes de pedir el segundo factor: ese desafío tiene su propio cupo (`2fa`). No se descuenta nada.
4. Buscar por `active_google_sub`. No buscar por correo. No crear usuario. No vincular.
5. Si no hay: 401 `google-not-linked`. Una cuenta dada de baja no aparece, porque `deleted_at` suelta el `sub`. La respuesta es la misma.
6. Si hay y el estado es `PENDING_EMAIL`: `pending-account`, antes de escribir la sesión. No emitir tokens.
7. Si puede entrar, el mismo criterio que el login con contraseña después de una clave correcta: `PENDING_COURSE` y `ACTIVE` entran, y rige la misma regla de segundo factor. Con la cookie de dispositivo de confianza de ESA cuenta (DEC-56): `recordLogin`, `recordLoginHistory` con el `ClientContext`, e `issueTokenPair`, las mismas cookies que `/2fa/verify`, y la respuesta lleva `trusted_device: true`. Sin ella: el mismo desafío que `/login` (`challenge_id`, `second_factor` `EMAIL` o `TOTP`), que se completa en `/2fa/verify`; con `EMAIL` se publica `EMAIL_2FA` solo al correo institucional. La ruta no acepta `force_challenge`: las acciones reforzadas que lo piden (baja de ADMIN, código de emergencia) se hacen con contraseña en `/login`. Un desafío de Google no ofrece como otro buzón el Gmail con el que se entró.

Si el mismo `sub` trae otro correo, y el secundario actual es el `google_email` anterior, se usa `moveGoogleEmail(email)`, que mueve las dos columnas juntas y deja el secundario verificado. Si el correo nuevo es institucional, o ya es el secundario de otra cuenta activa, no entrar, no cambiar nada y no publicar: 409 `google-email-unusable`.

Si el secundario es null, se usa `updateGoogleEmail(email)` cuando el correo nuevo no es institucional y no es el secundario de otra cuenta. Si no se puede, el mismo 409, sin crear un secundario y sin borrar el vínculo. No existe el caso «el secundario es otro correo»: el check de la base lo impide. Si la fila igual estuviera así, no entrar, no escribir y responder 409 `google-email-unusable`.

Publicar `GOOGLE_ACCOUNT_EMAIL_UPDATED` solo cuando el correo guardado sí cambió.

## Etapa 7. Kafka

Bandeja de salida, en la misma transacción que el cambio. Clave `userId`. No publicar el credential. El `sub` va en los eventos de dominio, no en los mails.

Registrar en `docs/KAFKA-EVENT-CONTRACTS.md`, versión 1. El aviso de pantalla no es un evento.

Mails nuevos en `notifications.events`. Se agregan a `EmailType`.

| Evento | Cuándo | `payload.variables` |
|---|---|---|
| `EMAIL_SECONDARY_EMAIL_CHANGE_CODE` | Código al institucional para guardar un secundario que no es el vínculo de Google | `firstNames`, `code`, `correo` |
| `EMAIL_SECONDARY_EMAIL_VERIFICATION` | Hay que probar el buzón nuevo | `firstNames`, `enlace` |
| `EMAIL_GOOGLE_LINK_CODE` | Código al institucional para vincular Google | `firstNames`, `code`, `correo` |

`correo` es la dirección que se quiere guardar: el secundario nuevo, o el email que informó Google. No es el destinatario. `payload.to` del código es el institucional. El de la verificación es el correo nuevo. `EMAIL_2FA` y `EMAIL_RESET_PASSWORD` se siguen usando.

El contrato fija el sentido del mail, no el HTML. `EMAIL_SECONDARY_EMAIL_CHANGE_CODE` tiene que decir que alguien intenta agregar `correo` como secundario y que, si es la persona, use el código. `EMAIL_GOOGLE_LINK_CODE` tiene que decir que alguien intenta vincular la cuenta de Google `correo` y que, si es la persona, use el código. Si ese repo no está en el alcance, no escribir ahí las plantillas: el evento igual se publica.

Dominio en `users.events`:

| Evento | Cuándo | Payload |
|---|---|---|
| `GOOGLE_ACCOUNT_LINKED` | El vínculo quedó guardado | `userId`, `googleSub`, `email`, `replacedSecondaryEmail` |
| `GOOGLE_ACCOUNT_UNLINKED` | Se borra el vínculo, por el DELETE o por el reemplazo del secundario | `userId`, `googleSub`, `email` del `google_email` que se va |
| `GOOGLE_ACCOUNT_EMAIL_UPDATED` | El mismo `sub` cambió el correo guardado | `userId`, `googleSub`, `previousEmail`, `email` |

`tpi-notifications` tiene que conocer los tres mails nuevos. Acá se escribe el contrato.

## Etapa 8. Documentación de código

En cada método nuevo de controller: Javadoc en inglés, `@Operation`, y `@ApiResponse` por cada status, nombrando el `type`. Javadoc en las clases y métodos públicos nuevos de servicio, política, máscara y verifier. No correr el comando javadoc.

## Etapa 9. Flujos

Crear `tpi-users/docs/flujos-correo-secundario-y-google.md`, en español, sin clases ni Redis. Tiene que contar:

- el secundario es un respaldo y no sirve para entrar
- Google entra a la cuenta ya existente, no crea una, y no pide código
- se puede tener una sola de las dos, o las dos cuando son el mismo correo
- quitar una no borra la otra
- el aviso de desvincular Google aparece después de escribir el correo, y solo si es distinto del de Google. Vale también si el secundario estaba vacío
- volver a poner el mismo Gmail de Google no desvincula Google y no pide el enlace de verificación
- el mail del código al institucional dice qué dirección se quiere agregar, o qué cuenta de Google se quiere vincular
- vincular Google con otro secundario pide aceptar el reemplazo
- el código al institucional va antes de guardar
- el primer código de acceso y el primer enlace de restablecimiento salen al institucional
- el pedido al secundario nombra el buzón, y repetirlo no salta al otro
- el reset al secundario dice si se envió o si no hay alternativo, y eso deja ver que la cuenta tiene secundario verificado

## Etapa 10. Pruebas

Integración contra `AbstractIntegrationTest`, con el verifier falso. Nombres de método como en `origin/develop`.

Secundario:

- sin Google, el código sale solo al institucional y el evento es `EMAIL_SECONDARY_EMAIL_CHANGE_CODE`
- ese alta no escribe `google_sub`, aunque el correo sea un Gmail
- código incorrecto no guarda nada
- agotar `max-attempts` borra el código, y pedir otro no reinicia el contador
- código correcto guarda sin verificar y publica `EMAIL_SECONDARY_EMAIL_VERIFICATION`
- el `email` del confirm, si no es el del intent, responde `pending-mismatch` y el código sigue
- el GET del enlace no gasta el token; el POST de uno válido sí, y marca verificado
- un token vencido, ya usado o inexistente responde `invalid-link` y no marca verificado
- reenviar invalida el enlace anterior
- reenviar uno verificado responde `secondary-already-verified`
- reenviar sin secundario responde `secondary-not-found`
- el mismo correo ya verificado responde `unchanged` y no manda mail
- el mismo correo ya guardado y sin verificar reenvía el enlace y no pide otro código
- quitar borra el secundario, no publica `GOOGLE_ACCOUNT_UNLINKED`, e invalida código, intent y enlace
- un confirm posterior a ese DELETE no guarda nada ni desvincula Google
- dominio institucional, subdominio, el correo de la cuenta, y un secundario ajeno verificado o sin verificar se rechazan antes del mail
- el código de secundario no invalida un código de login vivo, ni al revés
- un pedido nuevo reemplaza el intent anterior
- el cupo `secondary-activation` responde 429
- si la base rechaza el unique al confirmar, la respuesta es 409 y el código se puede volver a usar (restaurado con el TTL completo)

Google:

- sin secundario, el código correcto deja el `sub`, el Gmail verificado como secundario, y publica `GOOGLE_ACCOUNT_LINKED` con `replacedSecondaryEmail` vacío
- el mismo Gmail ya secundario no se duplica y igual exige el código
- otro secundario sin `accept_replacement` no manda código
- con `accept_replacement` y código correcto, suelta el anterior, y no se viola el check de la base
- código incorrecto no guarda el vínculo ni publica el evento de dominio
- `sub` ajeno, correo institucional y secundario ajeno, verificado o no, se rechazan
- credential inválido responde `invalid-google-credential` y no suma al cupo por `sub`
- con un navegador que no es de confianza, entrar con Google responde el desafío (`EMAIL` o `TOTP`) y no abre sesión
- con el dispositivo de confianza de la cuenta, entra sin código y sin mail, y la respuesta lleva `trusted_device: true`
- el código del desafío de Google abre la sesión; sin pedir recordar el navegador, la siguiente vez vuelve a pedirlo
- `PENDING_EMAIL` no recibe el código de vínculo
- desvincular publica `GOOGLE_ACCOUNT_UNLINKED` con el Gmail que se va, y conserva el secundario
- DELETE sin vínculo responde 404 `google-not-linked`
- quitar el secundario con Google vinculado deja el `sub` y vacía el secundario
- volver a cargar ese mismo `google_email` lo deja verificado sin `EMAIL_SECONDARY_EMAIL_VERIFICATION` y sin desvincular, también si el POST trae `accept_google_unlink: true`
- el `correo` de `EMAIL_SECONDARY_EMAIL_CHANGE_CODE` y de `EMAIL_GOOGLE_LINK_CODE` es la dirección nueva, y `payload.to` es el institucional
- reemplazar por otro correo, sin `accept_google_unlink`, no manda código
- aceptarlo y poner el código correcto desvincula Google, publica `GOOGLE_ACCOUNT_UNLINKED` con el Gmail viejo, y deja el correo nuevo sin verificar
- errar el código deja Google vinculado
- entre el pedido y el confirm, si otra cuenta toma el `sub` o el correo, no se guarda y el status es 409
- sin `users.google.client-id`, el vínculo y el ingreso responden `google-unavailable` y el login con contraseña sigue
- el cupo `google-link` responde 429

Ingreso y respaldo:

- login con contraseña y secundario verificado manda el primer `EMAIL_2FA` al institucional, y la respuesta trae `masked_email`, `channel: INSTITUTIONAL` y `alternate_available: true`
- sin secundario verificado, pedir `SECONDARY` no envía nada ni gasta el cupo de `2fa`
- pedir `SECONDARY` manda ahí y responde `AlternateCodeResponse`; pedirlo de nuevo no vuelve al institucional; pedir `INSTITUTIONAL` sí vuelve
- `challenge_id` es la clave JSON del login, de `/2fa/verify` y del alternate
- entrar con Google vinculado emite la misma sesión que `/2fa/verify`, registra el acceso y no publica `EMAIL_2FA`
- entrar con Google no vinculado no crea usuario y no dice de quién es el correo
- `PENDING_EMAIL` vinculado no recibe sesión
- una cuenta dada de baja no recibe sesión y responde `google-not-linked`, no `pending-account`
- cambiar el correo del mismo `sub`, cuando el secundario era el espejo, lo mueve con `moveGoogleEmail` sin violar el check, y publica `GOOGLE_ACCOUNT_EMAIL_UPDATED`
- si ese correo nuevo es institucional, o el secundario de otra cuenta, responde `google-email-unusable`, no entra y no publica
- si el secundario estaba vacío y el correo nuevo sirve, actualiza `google_email` y no crea un secundario
- si el secundario estaba vacío y el correo nuevo no sirve, no entra y no borra el vínculo
- un ingreso correcto limpia el cupo `google-login`; `google-not-linked`, `pending-account` y `google-email-unusable` suman; el credential inválido no
- dar de baja libera el `sub` y el secundario, y otra cuenta puede usarlos
- reset normal responde igual exista o no la cuenta
- reset al secundario con verificado responde `sent: true` y el mail va solo ahí
- reset al secundario sin verificado, o con institucional inexistente, responde `sent: false` y no manda mail
- escribir el correo personal en cualquiera de los dos reset no encuentra la cuenta
- un envío al secundario invalida un enlace institucional sin usar
- GitHub y Bitbucket se siguen vinculando sin estos códigos

# Términos y Condiciones versionables — Plan de implementación

> **Para agentes:** este documento está escrito para poder subirse tal cual a
> `docs/plans/terms-of-service.md` en `tpi-users` y a `docs/terms-of-service-parts.md`
> en `2026-PIV-TPI-FE` una vez aprobado, siguiendo el mismo estilo que
> `docs/plans/users-service.md` y `docs/secondary-email-and-google-parts.md`
> (tareas con checkbox `- [ ]`, Files/Depends on/Acceptance criteria por tarea).
> Cada tarea (`B1`..`B7` backend, `F1`..`F6` frontend) trae un contexto de una
> línea para que un sub-agente que solo lea esa tarea, sin el resto de la
> conversación, tenga suficiente orientación. Orden de dependencias en §4.

**Goal:** TyC versionables por un admin, con 4 secciones por rol, que nadie puede
evitar aceptar en su primer registro o login — ni el primer admin del sistema —
con un periodo de gracia configurable antes de que una versión se vuelva
obligatoria, auditoría completa de todo lo que pasa (quién aceptó, quién revocó,
quién publicó qué), e historial público e inmutable de todas las versiones que
existieron.

**Repos en alcance:** `tpi-users` (backend) y `2026-PIV-TPI-FE` (frontend). Se
investigaron además `tpi-notifications` y `tpi-backoffice` para buscar
mecanismos reusables (§5.5) — ver qué se reusa y qué queda fuera en §9.

**Reglas válidas en todo el plan:** rama `feature/terms-of-service` desde
`develop`, en cada repo. **Nunca se trabaja ni se commitea directo sobre
`develop`/`main`. No hay commits ni push sin permiso explícito del usuario**, en
ninguna tarea, de ningún agente, en ningún momento.

---

## 1 · Contexto

Hoy ambos repos tienen una implementación **parcial**: el backend exige aceptar
una versión fija (leída de un archivo de configuración) solo al registrarse, y el
frontend repite el mismo checkbox en 3 formularios distintos. Nadie vuelve a
comprobar nada después del alta. Dos tipos de cuenta —el admin inicial del
sistema (`AdminBootstrap`) y el admin creado por el comando de recuperación
(`AdminRecoveryCommand`)— ni siquiera pasan por un formulario, y hoy no tienen
ningún control de TyC.

El mecanismo de **gates** ya existente (`AccountGateInterceptor`/`SkipAccountGate`
en backend — `ACCOUNT_STATUS`, `PASSWORD`, `ONBOARDING` — y `gatesGuard` en
frontend) es la pieza clave a reutilizar: agregar `TERMS` como un cuarto gate es
consistente con cómo ya funciona el resto del sistema.

## 2 · Decisiones (DEC)

- **DEC-T01 — Modelo híbrido con periodo de gracia.** Toda versión nueva es, por
  default, solo notificada. El admin puede fijarle, además, una `enforcementDate`
  (entrada en vigencia obligatoria). Hasta esa fecha nadie es bloqueado: puede
  posponer la aceptación, leer cuando quiera o no leer nada. Desde esa fecha, el
  gate empieza a bloquear a quien no aceptó. Sin `enforcementDate`, la versión
  nunca bloquea. **La primera aceptación de una cuenta (nunca aceptó nada) es
  siempre bloqueante, sin excepción ni periodo de gracia.**
- **DEC-T02 — Un solo documento, 4 secciones.** `STUDENT`, `PROFESSOR`, `GESTOR`,
  `ADMIN` — una misma versión, no 4 documentos independientes.
- **DEC-T03 — Rechazar = logout, sin estado de cuenta nuevo.** `AccountStatus` no
  se toca; `DEACTIVATED` sigue terminal y sin relación con esto. El próximo login
  repite el mismo gate — **loop** hasta aceptar.
- **DEC-T04 — Alcance solo `users-service`.** No se agrega claim al JWT ni se
  toca `tpi-api-gateway`.
- **DEC-T05 — Cooldown configurable** entre publicaciones, en una tabla editable
  (`legal_settings`), no fijo en código.
- **DEC-T06 — Mailing real fuera de alcance.** Solo se prepara el evento emisor;
  consumirlo vía el canal de **mail** de `tpi-notifications` es una coordinación
  aparte, explícitamente pospuesta para no saturar de correo a toda la base de
  usuarios por cada versión.
- **DEC-T07 — Gestión de versiones solo `ADMIN`.** `GESTOR` no tiene ni siquiera
  acceso de lectura al panel de administración — no lo necesita: la transparencia
  para cualquier rol ya está cubierta por los endpoints públicos (DEC-T11/T14).
- **DEC-T08 — Seed obligatorio, transparencia total.** La migración siembra la
  primera versión, ya `ACTIVE`, con el `versionCode` que hoy usa la
  configuración, sin `enforcementDate`. Esto es solo la fila de la versión — **no**
  le asigna ninguna aceptación a nadie. `AdminBootstrap` y `AdminRecoveryCommand`
  crean la cuenta con `acceptedTermsVersion = NULL`, igual que hoy, sin
  excepción: ni el primer admin del sistema se salta el paso de ver la pantalla,
  leer el resumen y decidir si acepta o rechaza (escenario 2a).
- **DEC-T09 — Resumen de cambios visible antes del texto completo.** Cada
  versión lleva un `changeSummary` corto (2-3 líneas), visible primero en el
  alta, en el gate y en toda notificación. La mayoría acepta sin leer el
  documento entero; forzar la lectura completa genera fricción sin garantizar
  comprensión real — un resumen honesto es mejor diseño que no ofrecer nada.
- **DEC-T10 — Revocación voluntaria.** Cualquier usuario puede, en cualquier
  momento desde su perfil, retirar su aceptación sin que haya ninguna versión
  pendiente de reaceptación. Limpia su aceptación, cierra la sesión de inmediato,
  y lo deja en el mismo ciclo que el rechazo forzado (DEC-T03).
- **DEC-T11 — Transparencia: vigente y próxima versión.** Cualquier usuario
  logueado ve, desde su perfil, la versión `ACTIVE` (su sección) y la próxima
  `SCHEDULED` si existe, con `changeSummary` y fecha. Solo informativo.
- **DEC-T12 — Configurabilidad.** Todo parámetro numérico/temporal vive en
  `legal_settings`, nunca hardcodeado ni en `application.properties`. Hoy es
  `minDaysBetweenVersions`; la tabla está pensada para crecer sin tocar código.
- **DEC-T13 — Auditoría completa.** `TermsAcceptance` es un **log de eventos**
  (`ACCEPTED` | `REVOKED`), no "última aceptación" — nada se pisa.
  `TermsVersion`/`LegalSettings` siguen el patrón `*_audit` que ya usa
  `users`/`users_audit`: toda creación, edición, programación, cancelación o
  cambio de configuración queda con su rastro.
- **DEC-T14 — Historial público e inmutable.** Ninguna versión se borra nunca
  (`status = RETIRED`). Endpoint público `GET /legal/terms/history` (liviano, sin
  texto completo) + sección discreta/colapsada en el perfil (no es un ítem de
  navegación principal, no se va a usar seguido). Más el historial **personal**
  de cada usuario (`GET /me/terms/history`): transparencia en ambas direcciones.
- **DEC-T15 — Notificación por el canal in-app ya existente, no un banner
  bespoke ni mail.** `tpi-notifications` ya tiene un canal in-app maduro
  (`user_notifications`, campana, SSE, "trigger catalog" data-driven — ver
  §5.5) separado del canal de mail. En vez de construir un banner propio,
  `tpi-users` publica dos eventos de dominio por el outbox existente:
  `TermsVersionPublished` (al activarse cualquier versión) y
  `TermsVersionEnforcementReached` (al cruzar la `enforcementDate`). Darlos de
  alta en el trigger catalog de `tpi-notifications` es trabajo de **ese** repo
  — fuera de las dos repos de este plan, documentado como dependencia (igual
  que DEC-T06). Mientras esa integración no exista, el frontend mantiene un
  banner propio simple **como fallback interino** (F4), reemplazable sin tocar
  nada del backend una vez que la campana lo reemplace.
  **Qué pasa cuando ambos lados terminen su parte** (`tpi-notifications`
  registra el trigger, nosotros ya estamos publicando el evento): el
  frontend **no necesita ningún cambio adicional**, porque `2026-PIV-TPI-FE`
  ya consume la campana/SSE genéricamente para otras features (challenges,
  mercado); alcanza con que `target_url` resuelva a rutas que este mismo plan
  ya construye (`/profile`, `/accept-terms`). El banner de F4 y la campana no
  son mutuamente excluyentes — el día que la campana funcione, es una decisión
  de producto (no bloqueante, cambio aislado a un componente) si conviene
  retirar el banner o dejar los dos. El volumen de la notificación (una fila
  en `user_notifications` por usuario activo) es mucho más liviano que mail,
  pero sigue siendo una operación masiva — se lo señalamos explícitamente al
  equipo de notificaciones en el documento de coordinación, no es algo que
  debamos resolver nosotros.
- **DEC-T16 — Multilenguaje de punta a punta.** La plataforma ya es
  multi-idioma (`es.json`/`en.json`, patrón `I18nPort`/`TPipe`). Todo lo nuevo
  de este plan sigue esa convención en dos niveles distintos:
  1. **Copy de UI** (botones, títulos de banner y de notificación, labels del
     panel admin, textos de `accept-terms-page`) — siempre por claves de
     i18n, nunca hardcodeado, igual que ya hacen bien
     `invitation-register-page`/`staff-invitation-page` (a diferencia de
     `register-page`, que hoy viola esa regla; al reemplazar su
     implementación de TyC con el componente compartido de F2, esa porción
     puntual queda corregida de paso, sin tocar el resto de esa pantalla).
  2. **El contenido legal en sí** (las 4 secciones por rol + el
     `changeSummary`) también tiene que ser multilenguaje — no alcanza con
     traducir los botones alrededor de un texto legal que el usuario
     realmente tiene que leer y que quedaría en un solo idioma. El admin
     completa el contenido por cada locale que soporte la plataforma (hoy
     `es`/`en`), con un locale de fallback configurable (se suma a
     `legal_settings`, DEC-T12) para cuando falte alguno.

## 3 · Matriz completa de escenarios

| # | Situación | Qué ve el usuario | Si acepta | Si rechaza / ignora |
|---|---|---|---|---|
| 1a | Alta por formulario, versión vigente enviada | Checkbox + `changeSummary` en el form | Cuenta creada con la versión aceptada desde el día 0 | No se puede enviar sin tildar; forzado → `400` |
| 2a | **Primer login** sin formulario (bootstrap, CLI de recuperación) — versión `NULL` | Gate directo a `/accept-terms`, **sin periodo de gracia** | Gate se libera, entra al dashboard | Logout + aviso → loop hasta aceptar (DEC-T03) |
| 3 | Login normal, ya aceptó la vigente | Entra directo, sin gate ni banner | — | — |
| 4a | Versión nueva **sin** `enforcementDate` | Notificación in-app (DEC-T15) o banner fallback + `changeSummary` | "Entendido" → marca vista, no es aceptación formal | No hay "rechazar": nunca bloquea |
| 5a | Versión nueva **con** `enforcementDate` futura (gracia en curso) | Notificación/banner con cuenta regresiva + `changeSummary` | Puede aceptar ya o posponer sin consecuencia | Puede ignorarlo mientras la fecha no llegue — no hay bloqueo ni "rechazo" todavía |
| 5b | La `enforcementDate` de 5a **ya llegó**, sin aceptar | Mismo gate que 2a | Acepta, se libera | Logout + loop (DEC-T03) |
| 6 | La `enforcementDate` llega **con sesión ya abierta** | El próximo request pasa de `200` a `403 terms-pending` — comparación de fecha en caliente, sin evento que disparar | Interceptor redirige a `/accept-terms` | Igual que 5b |
| 7a | Admin publica antes del cooldown | — | `409` con la fecha mínima | — |
| 7b | Admin programa `effectiveFrom` futuro, con o sin `enforcementDate` | — | El job activa la versión ese día; corre el periodo de gracia | — |
| 7c | Admin intenta programar una versión mientras **ya hay otra `SCHEDULED`** | — | `409`: hay que cancelar la actual o esperar a que se active | — |
| 8 | Instalación nueva / primera versión | Migración siembra `ACTIVE` sin `enforcementDate` (DEC-T08) | Usuarios que ya aceptaron no se ven afectados | Solo cae en el gate quien tenga versión `NULL` (2a) |
| 9 | Usuario **revoca voluntariamente** (sin gate activo) | Botón "Retirar mi aceptación" + confirmación | No aplica | Logout inmediato, loop en el próximo login (2a) |
| 10 | Usuario consulta la sección de TyC en su perfil | Vigente + próxima si existe (DEC-T11) | No aplica | No aplica — solo lectura |
| 11 | Usuario abre "Ver versiones anteriores" | Lista liviana de `RETIRED`, expandible (DEC-T14) | No aplica | No aplica — público, nunca se borra nada |
| 12 | Usuario consulta su propio historial | Eventos `ACCEPTED`/`REVOKED` en orden (DEC-T13/T14) | No aplica | No aplica |

**Nota sobre el rechazo:** no hay endpoint de "rechazar"; es cerrar sesión
(DEC-T03), y solo aplica cuando el gate está activo (2a, 5b, 6). En 4a/5a no hay
nada que rechazar porque nada bloquea todavía.

**Nota sobre "primer login" vs. "cualquier login":** el gate no distingue el
primer login de cualquier otro. Un usuario que se registró aceptando una
versión y tarda en loguear por primera vez cae, en ese login, en el mismo
camino que cualquier login posterior: si mientras tanto se publicó una versión
nueva sin `enforcementDate`, ve el banner (4a); si tiene `enforcementDate`
futura, ve la cuenta regresiva (5a); si la `enforcementDate` ya pasó, cae
directo en `/accept-terms` (5b) — sin ningún caso especial ni error, es la
misma regla general evaluada en ese momento.

### Primera aceptación por rol

| Rol | Cómo nace la cuenta | ¿Ve `/accept-terms`? | Dónde acepta |
|---|---|---|---|
| Estudiante | Self-signup o invitación de cohorte | **Nunca** | En el form de alta, sección "Estudiante" |
| Profesor | Self-signup whitelisteado o invitación de staff | **Nunca** | En el form/invitación, sección "Profesor" |
| Gestor | Igual que Profesor | **Nunca** | Igual, sección "Gestor" |
| Admin (invitado por otro admin) | Invitación de staff | **Nunca** | En el link de invitación, sección "Admin" |
| Admin (`AdminBootstrap`) | Automático al arrancar limpio | **Sí** (2a) | En `/accept-terms`, sección "Admin" |
| Admin (`AdminRecoveryCommand`) | CLI de recuperación | **Sí** (2a) | En `/accept-terms`, sección "Admin" |

El gate de "primer login sin formulario" es, en la práctica, solo para los dos
casos de admin de infraestructura. En re-aceptación, cada rol ve únicamente **su
propia sección**, nunca las 4 juntas.

---

## 4 · Orden de ejecución y paralelización

```
Backend (tpi-users)                       Frontend (2026-PIV-TPI-FE)
B1 → B2 → B3 → B4 → B5 → B6 → B7           F1 ⟶ (contrato de API, §6) ⟶ F2 → F3 → F4
                                                                          ↳ F5 (tras B5) → F6
```

Dos agentes, uno por repo. Dentro de `tpi-users`, `LegalController.java`
(público+persona) y `LegalAdminController.java` (admin) son archivos
independientes dentro de B5 — si se quisiera paralelizar más, B5 se puede
partir en dos sin conflicto de archivos. El resto de las tareas backend son
secuenciales (cada una depende del esquema o del gate anterior). En frontend,
F1/F2 no necesitan el backend corriendo (solo el contrato de §6); F3/F5
necesitan los endpoints reales para probarse de punta a punta.

**Antes de empezar (verificado en esta sesión):** hacer `git fetch`/`pull` de
`develop` en ambos repos antes de arrancar — el checkout local de
`2026-PIV-TPI-FE` llegó a estar 66 commits atrás de `origin/develop` sin que
se notara. Se confirmó que ninguno de esos commits toca los archivos de los
que depende este plan (`register-page`, `profile-page`, `gates.guard.ts`,
`permissions.service.ts`, `admin/slices`), pero trajeron dos cosas a tener en
cuenta para F2-F5:
- **`docs/design/SKILL.md`** — skill obligatoria, "entry point for any UI
  work", exige consumir todo de `@2026-p4-fe/ui` y remite a las skills de
  accesibilidad/Nielsen/overlays. Cargarla antes de construir cualquier
  pantalla nueva de este plan.
- **`docs/skills/ui-review/`** — harness nuevo (con hook de pre-push) que
  chequea automáticamente uso del UI kit y **texto hardcodeado** — en los
  hechos, una verificación automatizada de DEC-T16. Las tareas F2-F5 deberían
  pasarlo como parte de su Acceptance, no solo `npm run verify`.

(`tpi-notifications` y `tpi-backoffice` se investigaron sobre `main`, no
`develop` — verificado después: los commits de más que tiene `develop` en
ambos no tocan nada del canal in-app ni del catálogo de parámetros, así que
los hallazgos de DEC-T15 y la sección §9 siguen siendo válidos.)

**Skill Hub de la cátedra (marketplace-utn.tech):** ambos repos ya tienen su
`.mcp.json` (sin ninguna key, solo referencia `SKILL_HUB_API_KEY`). Cualquier
agente que trabaje en este plan debe consultar y usar las skills del Skill
Hub cuando correspondan (convenciones institucionales, contratos entre
servicios), siguiendo la instrucción ya existente en los `AGENTS.md` de cada
repo.

**Repo de UI (`2026-PIV-TPI-UI-KIT`):** es la librería `@2026-p4-fe/ui`. No se
toca directamente en este plan — F2-F5 solo consumen componentes ya
publicados. Si falta alguno, se abre un issue ahí (lo exige
`docs/design/SKILL.md` del front); nunca se arma un componente suelto por
fuera del kit.

**Commits — regla dura confirmada en ambos repos:** `tpi-users/AGENTS.md` y
`2026-PIV-TPI-FE/AGENTS.md` ya prohíben explícitamente cualquier línea de
atribución de IA (`Co-Authored-By: Claude`, "Generated with", etc.) en los
commits. Ningún commit de este plan lleva esa línea — el autor es siempre el
usuario, nunca el agente.

---

## 5 · Backend (`tpi-users`) — Tareas

### Task B1 — Esquema y entidades

**Contexto para el agente:** esta es la primera tarea, crea el esquema que todo
lo demás usa. No depende de nada.

**Files:** `V105__terms_versions.sql`, `V106__users_terms_notice.sql` ·
`TermsVersion`, `TermsAcceptance`, `LegalSettings`, `TermsVersionStatus` ·
`User.java` (+ `termsLastSeenVersion`).

- [ ] Tabla `terms_versions`: `status`, `effective_from`, `enforcement_date
  DATETIME(6) NULL` (`NULL` = nunca bloquea), auditoría. **El contenido ya NO
  son 4 columnas planas** — ver las dos tablas hijas siguientes (DEC-T16)
- [ ] Tabla hija `terms_version_sections` (`terms_version_id`, `role`,
  `locale`, `content` LONGTEXT), clave única `(terms_version_id, role,
  locale)` — una fila por combinación rol × idioma (DEC-T16)
- [ ] Tabla hija `terms_version_summaries` (`terms_version_id`, `locale`,
  `summary`), clave única `(terms_version_id, locale)` — el `changeSummary`
  no es por rol, solo por idioma (DEC-T09 + DEC-T16)
- [ ] Tabla `terms_acceptances`: **log de eventos** (`event_type`: `ACCEPTED` |
  `REVOKED`), no solo "última aceptación" (DEC-T13)
- [ ] Tabla `legal_settings` (fila única, `min_days_between_versions` +
  `fallback_locale` default `"es"`, pensada para crecer sin tocar código,
  DEC-T12/DEC-T16)
- [ ] `TermsVersion` y `LegalSettings` con su propia tabla `*_audit`
  (`terms_versions_audit`, `legal_settings_audit`), mismo patrón que
  `users`/`users_audit` (DEC-T13)
- [ ] **Seed (DEC-T08):** primera versión ya `ACTIVE`, `version_code` igual al
  valor actual de `users.legal.terms-version`, sin `enforcement_date`
- [ ] Columna `terms_last_seen_version` en `users` + reflejo en `users_audit`
- [ ] **Verificar explícitamente que `AdminBootstrap.java` y
  `AdminRecoveryCommand.java` NO seteen `acceptedTermsVersion`** al crear el
  usuario — debe quedar `NULL`, sin excepción ni shortcut para el primer admin

**Acceptance:** `mvn test` pasa con el esquema migrado; una sola fila `ACTIVE`
tras migrar en limpio; un usuario fixture con la versión sembrada no queda
pendiente; **un admin creado por `AdminBootstrap` tiene `acceptedTermsVersion
NULL`** y cae en el gate (2a) en su primer login.

### Task B2 — Servicio de gestión de versiones

**Contexto para el agente:** la lógica de negocio de crear/publicar versiones.
Depende de B1 (el esquema).

**Files:** `TermsVersionService.java`, `LegalSettingsService.java` · nuevos
tipos en `ApiException`/`ErrorTypes`.

**Depends on:** B1.

- [ ] Crear/editar borrador: contenido por rol **y por locale** (DEC-T16),
  `changeSummary` por locale; programar/publicar con `effectiveFrom` y
  `enforcementDate` opcional
- [ ] Validación: el **locale de fallback** (`legal_settings.fallback_locale`,
  default `es`) es obligatorio para las 4 secciones y el `changeSummary`; los
  demás locales son opcionales — si falta uno al servir, se usa el fallback
- [ ] Validación de cooldown (DEC-T05): `409` con fecha mínima si no cumple
- [ ] Validación: `enforcementDate >= effectiveFrom` si se fija
- [ ] **Validación: `effectiveFrom >= now`** — no se puede programar hacia el
  pasado (salvo el seed de la migración, que es un caso aparte)
- [ ] **Validación: solo puede existir una versión `SCHEDULED` a la vez**
  (escenario 7c) — `409` indicando que hay que cancelarla o esperar a que se
  active. Usar el mismo `SELECT … FOR UPDATE` sobre la fila activa/programada
  que ya cubre el cooldown, para que las dos validaciones sean atómicas frente
  a dos admins publicando al mismo tiempo
- [ ] Cancelar una `SCHEDULED`, vuelve a `DRAFT`
- [ ] **Eliminar (hard delete) un `DRAFT` que nunca llegó a `SCHEDULED`** —
  higiene administrativa; una vez que una versión pasó por `SCHEDULED` o
  `ACTIVE`, nunca se borra (DEC-T14), ni siquiera si se cancela

**Acceptance:** tests unitarios de cada validación (cooldown, orden de fechas,
fecha pasada, doble `SCHEDULED`, borrado de borrador vs. borrado bloqueado de
algo ya programado/activo/retirado).

### Task B3 — Scheduler de activación + eventos de dominio

**Contexto para el agente:** el job que decide qué versión es la vigente, y la
puerta de entrada al canal de notificaciones in-app de otro repo (DEC-T15) —
esta tarea NO integra con `tpi-notifications`, solo emite el evento con la
forma correcta para cuando esa integración se haga.

**Files:** `TermsVersionActivationJob.java` (mismo patrón `@Scheduled` del
repo).

**Depends on:** B1, B2.

- [ ] Promueve `SCHEDULED → ACTIVE` al llegar `effectiveFrom`, retira la
  anterior a `RETIRED`. El job es naturalmente tolerante a downtime: si el
  servidor estuvo caído justo en el instante de activación, la activa en el
  próximo tick (poll simple, sin estado que recuperar)
- [ ] **El gate (B4) no necesita ningún job** para bloquear: compara `now`
  contra `enforcementDate` en caliente en cada request. El job solo decide qué
  versión es la vigente
- [ ] Al activar cualquier versión, escribe al outbox un evento
  `TermsVersionPublished` (envelope estándar del repo, DEC-12 del
  `users-service.md`) — es el evento que, del lado de `tpi-notifications`,
  dispararía la notificación in-app (DEC-T15, fuera de esta tarea)
- [ ] Al cruzar la `enforcementDate` de la versión activa, escribe
  `TermsVersionEnforcementReached` — análogo, para una notificación de "ya es
  obligatorio"

**Acceptance:** test de integración de la transición de estados; nunca dos
`ACTIVE` a la vez; ambos eventos quedan en la tabla de outbox con el envelope
correcto (no hace falta que lleguen a ningún topic real de Kafka para que el
test pase, solo que la fila exista con el payload correcto).

### Task B4 — Gate `TERMS`

**Contexto para el agente:** extiende el mecanismo de gates ya existente del
repo (`AccountGateInterceptor`). Depende de B1.

**Files:** `AccountGateInterceptor.java`, `SkipAccountGate.java`, nuevo
`terms-pending`.

**Depends on:** B1.

- [ ] Pendiente si: `acceptedTermsVersion IS NULL` (siempre, sin periodo de
  gracia), **o** `activeVersion.enforcementDate != null && now >=
  activeVersion.enforcementDate && acceptedTermsVersion != activeVersion.versionCode`
- [ ] Eximir `GET /me`, los endpoints de aceptación/dismiss/`revoke` **y los de
  historial** (`/legal/terms/history`, `/me/terms/history`) de **todos** los
  gates pendientes a la vez (non-negotiable #4 de `AGENTS.md`) — son
  informativos, no deberían quedar atrapados detrás del propio gate que
  describen

**Acceptance:** IT de cada combinación: nunca aceptó (bloquea siempre),
`enforcementDate` futura (no bloquea), `enforcementDate` pasada sin aceptar
(bloquea), gates simultáneos, endpoints de historial accesibles con cualquier
gate pendiente.

### Task B5 — Endpoints REST

**Contexto para el agente:** la superficie HTTP de todo lo anterior. Depende de
B1, B2, B4. `LegalController.java` (público+persona) y `LegalAdminController.java`
(admin) son archivos independientes — se pueden paralelizar entre dos agentes
si se prefiere.

**Files:** `LegalController.java`, `LegalAdminController.java` (nuevo), `/me`.

**Depends on:** B1, B2, B4.

- [ ] Admin: crear/editar/programar/cancelar/**eliminar borrador** versiones,
  settings
- [ ] Público: TyC vigente (4 secciones + `changeSummary` + `enforcementDate` +
  `upcoming`); histórico por versión puntual; **`GET /legal/terms/history`**
  **paginado** (usar `PaginatedResponse<T>`, convención ya existente en el
  repo), listado liviano de todas las `RETIRED`. **Todos reciben un `locale`
  (query param) y devuelven el contenido ya resuelto en ese idioma, con
  fallback aplicado del lado del servidor (DEC-T16)** — el frontend nunca
  maneja un blob multi-idioma, solo el texto final
- [ ] Persona: `accept`, `dismiss-notice`, `revoke` (DEC-T10: limpia la
  aceptación, termina la sesión, escribe evento `REVOKED`), `/me` extendido con
  `currentTermsEnforcementDate`, **`GET /me/terms/history` paginado** (eventos
  `ACCEPTED`/`REVOKED` del usuario)

**Acceptance:** IT de flujo admin completo, incluyendo publicar con
`enforcementDate` futura y verificar que no bloquea hasta esa fecha; historial
paginado respeta `page`/`size`; borrar un borrador nunca programado funciona,
borrar uno ya programado/activo/retirado da `409`.

### Task B6 — Tests end-to-end de la matriz completa

**Contexto para el agente:** cubre todos los escenarios de §3. **Atención
especial a un riesgo de testing propio de este repo**: los IT usan un
Testcontainer de MySQL compartido para toda la JVM, sin limpieza entre clases
(ver `AbstractIntegrationTest`). Mutar la versión `ACTIVE` global en un test
(activar una nueva, por ejemplo) afecta a **cualquier otro test** que corra
después en la misma JVM, incluidos los de `RegistrationIT` u otros que ya
existían. Para no romper tests ajenos: cualquier test que compare contra "la
versión vigente" debe leerla dinámicamente (consultar el repositorio), nunca
asumir un string fijo como `"v1"`; y los tests que mutan el estado global
(activar, retirar, programar) deben vivir todos en `TermsOfServiceIT` con esto
documentado en un comentario de clase, no desperdigados.

**Files:** `TermsOfServiceIT.java` (nuevo).

**Depends on:** B1-B5.

- [ ] Un test por fila de la matriz (1a, 2a, 3, 4a, 5a, 5b, 6, 7a, 7b, 7c, 8,
  9, 10, 11, 12), incluyendo el paso del tiempo de 5a a 5b
- [ ] Revisar que `RegistrationIT` y cualquier otro IT existente que hoy
  compare contra una versión de TyC hardcodeada se ajuste a leerla
  dinámicamente, para no quedar roto por los tests nuevos

**Acceptance:** `mvn verify` pasa completo, incluyendo el resto de la suite de
IT que ya existía (no solo los tests nuevos).

### Task B7 — Documentación institucional

**Contexto para el agente:** deja todo lo decidido por escrito en el formato
que ya usa el repo. Se puede escribir en paralelo a B2-B6, se cierra al final.

**Files:** `docs/SPEC-terms-of-service.md`, `docs/KAFKA-EVENT-CONTRACTS.md`.

**Depends on:** B1-B6 (contenido), pero no bloquea su ejecución.

- [ ] Decisiones DEC-T01..DEC-T15 documentadas en el formato ya usado por el
  repo
- [ ] `TermsVersionPublished` y `TermsVersionEnforcementReached` documentados
  en `KAFKA-EVENT-CONTRACTS.md`, marcados explícitamente como **"evento
  publicado, sin consumidor confirmado todavía"** — la integración del lado de
  `tpi-notifications` es un issue aparte (DEC-T15)

---

## 6 · Contrato de API

```
GET  /api/users/public/legal/terms?locale=es
  → { versionCode, effectiveFrom, enforcementDate, changeSummary,
      sections: { STUDENT, PROFESSOR, GESTOR, ADMIN },
      upcoming: { versionCode, effectiveFrom, enforcementDate, changeSummary, sections } | null }
  (changeSummary y cada section ya vienen resueltos en el locale pedido, con
   fallback a legal_settings.fallbackLocale si ese locale no tiene contenido — DEC-T16)

GET  /api/users/public/legal/terms/{versionCode}?locale=es   → igual forma, versión puntual

GET  /api/users/public/legal/terms/history?locale=es&page&size
  → PaginatedResponse<{ versionCode, status, effectiveFrom, retiredAt, changeSummary }>

GET  /api/users/me   (extiende lo que ya existe)
  → { ...lo actual..., termsVersion, termsAcceptedAt,
      currentTermsVersion, currentTermsEnforcementDate,
      termsReacceptanceRequired, newerTermsAvailable }

GET  /api/users/me/terms/history?page&size
  → PaginatedResponse<{ versionCode, eventType: "ACCEPTED" | "REVOKED", occurredAt }>

POST /api/users/me/terms/accept         body { termsVersion }      → 204 | 400
POST /api/users/me/terms/dismiss-notice body {}                    → 204
POST /api/users/me/terms/revoke         body {}                    → 204

-- Admin (rol ADMIN) --
GET    /api/users/admin/legal/terms-versions
POST   /api/users/admin/legal/terms-versions
       body { sections: { STUDENT: {es, en}, PROFESSOR: {...}, GESTOR: {...}, ADMIN: {...} },
              changeSummary: { es, en } }
PATCH  /api/users/admin/legal/terms-versions/{id}     body (igual forma que POST)
POST   /api/users/admin/legal/terms-versions/{id}/schedule
       body { effectiveFrom, enforcementDate? }  → 200 | 409 { nextAllowedDate }
POST   /api/users/admin/legal/terms-versions/{id}/cancel
DELETE /api/users/admin/legal/terms-versions/{id}     → 204 (solo si nunca fue SCHEDULED) | 409
GET    /api/users/admin/legal/settings
PATCH  /api/users/admin/legal/settings                body { minDaysBetweenVersions, fallbackLocale }

Error nuevo: 403 application/problem+json type=".../terms-pending"
```

Los endpoints de admin son los únicos que manejan el blob multi-locale completo
(`{es, en, ...}` por cada sección y por el `changeSummary`) — el admin ve y
edita todos los idiomas a la vez en el panel. Los endpoints públicos/persona
siempre devuelven un solo idioma ya resuelto (DEC-T16).

Todas las fechas (`effectiveFrom`, `enforcementDate`, `occurredAt`, `retiredAt`)
son `Instant` en UTC, como el resto del repo (DEC-20.2 de `users-service.md`). El
frontend convierte local↔UTC en el borde, nunca al revés.

---

## 7 · Frontend (`2026-PIV-TPI-FE`) — Tareas

### Task F1 — Modelo y claims

**Contexto para el agente:** los tipos TypeScript y el estado de sesión que
todo lo demás usa. No necesita el backend corriendo, solo el contrato de §6.

**Files:** `core/models/auth.model.ts`, `core/services/token-store.service.ts`.

- [ ] `TermsOfService` con `versionCode`, `effectiveFrom`, `enforcementDate`
  (nullable), `changeSummary`, `sections: Record<Role, string>`, `upcoming` —
  **strings simples, ya resueltos por el backend en el idioma activo de la
  app** (DEC-T16); el servicio que llama a estos endpoints manda el locale
  actual de `I18nPort` como query param
- [ ] `claimsFromMe()` agrega `termsReacceptanceRequired`,
  `newerTermsAvailable`, `termsEnforcementDate`

**Acceptance:** `npm run lint:all` pasa; test unitario de `claimsFromMe()`.

### Task F2 — Componente compartido `terms-acceptance` + historial

**Contexto para el agente:** la pieza visual que se reusa en 5 lugares
distintos (3 formularios de alta, perfil, gate). Depende de F1.

**Files:** `features/auth/ui/terms-acceptance/` (nuevo), reemplaza las 3
duplicaciones, `profile-page`.

**Depends on:** F1.

- [ ] `changeSummary` visible primero, arriba del texto completo (DEC-T09)
- [ ] Checkbox + drawer expandible, sección según rol
- [ ] **Todo el copy propio del componente** (label del checkbox, botón "ver
  más", textos de las secciones de historial) **va por `I18nPort`/`TPipe`
  y claves en `es.json`/`en.json`**, nunca hardcodeado (DEC-T16) — este
  componente reemplaza la implementación de `register-page`, que hoy viola
  esa regla con strings en español hardcodeados; al reemplazarla, esa porción
  queda corregida de paso (no se toca el resto de `register-page`)
- [ ] En `profile-page`: sección "Próxima versión" (si hay `SCHEDULED`,
  DEC-T11) + botón "Retirar mi aceptación" con `GenericModal` de confirmación
  (DEC-T10)
- [ ] Sección discreta y colapsada **"Ver versiones anteriores"** (no un ítem
  de navegación principal, DEC-T14), paginada, cada entrada expandible al
  texto completo
- [ ] Sección **"Mi historial"**: línea de tiempo simple, paginada, de los
  propios eventos `ACCEPTED`/`REVOKED` (DEC-T13/T14)
- [ ] Cualquier fecha mostrada se formatea en huso local del navegador a
  partir del UTC que manda el backend

**Acceptance:** los 3 formularios de alta siguen funcionando igual; tests
Vitest; `npm run verify` pasa.

### Task F3 — Gate obligatorio + interceptor

**Contexto para el agente:** el bloqueo real. Depende de F1/F2; para probarse
de punta a punta necesita B4/B5.

**Files:** `core/guards/gates.guard.ts`, `auth.routes.ts`,
`accept-terms-page/` (nuevo), `core/interceptors/`.

**Depends on:** F1, F2. Para E2E, B4/B5.

- [ ] 4º check: `termsReacceptanceRequired()` → `/accept-terms` (el backend ya
  decidió, el front no recalcula fechas)
- [ ] "Aceptar" / "No acepto" (logout, DEC-T03)
- [ ] Interceptor: `403 terms-pending` en cualquier momento redirige sin
  esperar logout/login (escenario 6)

**Acceptance:** test del guard; test de "No acepto" → logout; manual de 2a,
5b, 6.

### Task F4 — Banner no bloqueante (fallback interino, DEC-T15)

**Contexto para el agente:** esta pieza es deliberadamente temporal. El canal
correcto a futuro es la campana de notificaciones de `tpi-notifications`
(DEC-T15), pero integrar con ese repo queda fuera de esta iteración. Se
construye un banner simple **ahora** para no depender de otro equipo, diseñado
para poder borrarse sin tocar nada del backend el día que la campana lo
reemplace (el backend ya expone todo lo necesario vía `/me`, no vía este
banner).

**Files:** banner del shell, `dismissTermsNotice()`.

**Depends on:** F1, F2.

- [ ] Variante simple (sin `enforcementDate`): aviso + `changeSummary`
- [ ] Variante con cuenta regresiva (`enforcementDate` futura): "a partir del
  {fecha} vas a tener que aceptar los nuevos términos" + `changeSummary` +
  opción de aceptar ya mismo
- [ ] Visible solo si `newerTermsAvailable` y no `termsReacceptanceRequired`

### Task F5 — Panel de administración de TyC

**Contexto para el agente:** la única pantalla de este feature que usa un
admin. Depende de F1; para E2E necesita B5.

**Files:** `features/admin/slices/18-legal-terms/` (nuevo),
`permissions.service.ts` (capability `manageTerms`, DEC-T07).

**Depends on:** F1. Para E2E, B5.

- [ ] Form con `changeSummary` + 4 secciones, **cada uno con un selector de
  idioma** (DEC-T16): el locale de fallback (`es` por default) es obligatorio,
  los demás son opcionales — el form avisa claramente qué idiomas quedan sin
  contenido antes de publicar (van a mostrar el fallback, no un vacío)
- [ ] `effectiveFrom` + `enforcementDate` opcional — **el date-picker trabaja en
  huso local pero convierte a UTC antes de enviar**, y muestra las fechas ya
  guardadas convertidas de UTC a local
- [ ] Si ya hay una versión `SCHEDULED`, mostrarlo claramente y bloquear la UI
  de programar otra (escenario 7c) hasta cancelarla
- [ ] Botón "Eliminar borrador" (solo visible si nunca fue `SCHEDULED`)
- [ ] Programar/cancelar, settings de cooldown
- [ ] `GESTOR` no ve esta slice en absoluto (DEC-T07)

**Acceptance:** un `GESTOR` no entra a la slice; flujo manual: crear → editar →
programar con `enforcementDate` futura → ver cuenta regresiva en otro usuario →
al pasar la fecha, ese usuario cae en el gate; intentar programar una segunda
versión mientras hay una `SCHEDULED` muestra el error correcto.

### Task F6 — Tests y pulido i18n

**Contexto para el agente:** cierre de calidad de todo F1-F5.

**Depends on:** F2-F5.

- [ ] `npm run verify` completo
- [ ] Accesibilidad WCAG 2.2 AA (focus trap con `OverlayFocusDirective`)

---

## 8 · Plan de testing exhaustivo

| Escenario | Tipo de test | Qué verifica |
|---|---|---|
| 1a | IT de servicio | `RegistrationIT` rechaza `400` sin versión o con versión vieja |
| 2a | IT HTTP | `acceptedTermsVersion=null` → `403` siempre, sin periodo de gracia |
| 3 | IT HTTP | Ningún `403` |
| 4a | IT HTTP | Sin `enforcementDate`, nunca bloquea |
| 5a | IT HTTP | Con `enforcementDate` futura, no bloquea todavía |
| 5b | IT HTTP | Al pasar la fecha (reloj simulado), empieza a bloquear |
| 6 | IT HTTP | Sesión viva, mismo resultado que 5b, sin job ni evento necesario |
| 7a | Unitario | Cooldown incumplido → `409` |
| 7b | IT del job | Activación programada, nunca dos `ACTIVE` |
| 7c | Unitario | Programar con otra ya `SCHEDULED` → `409` |
| `enforcementDate < effectiveFrom` / `effectiveFrom` pasado | Unitario | Rechazado |
| 8 | Test de migración | Una sola fila `ACTIVE` sin `enforcementDate` tras migrar |
| 9 | IT HTTP | `revoke` limpia la versión aceptada, termina la sesión, deja evento `REVOKED` |
| 10 | IT de servicio | `/legal/terms` expone `upcoming` solo cuando hay `SCHEDULED` |
| 11 | IT de servicio | `/legal/terms/history` lista todas las `RETIRED`, paginado, nunca desaparece una |
| 12 | IT de servicio | `/me/terms/history` devuelve, en orden, los eventos del usuario |
| Eventos de outbox | IT del job | `TermsVersionPublished`/`TermsVersionEnforcementReached` quedan con el envelope correcto |
| Auditoría de admin | Test de migración/unitario | `terms_versions_audit`/`legal_settings_audit` registran cada cambio |
| Borrado de borrador | Unitario | `DRAFT` nunca programado se borra; `SCHEDULED`/`ACTIVE`/`RETIRED` → `409` |
| Gates simultáneos | IT HTTP | `accept` no deja atascado en `ONBOARDING`; endpoints de historial accesibles con cualquier gate pendiente |
| Aislamiento de tests | — | Ningún IT existente (`RegistrationIT`, etc.) asume un `versionCode` fijo; los tests que mutan la versión global viven todos en `TermsOfServiceIT` |
| Locale sin contenido (DEC-T16) | IT de servicio | Pedir un locale sin contenido devuelve el `fallbackLocale`, nunca un texto vacío |
| Crear/publicar sin el locale de fallback | Unitario | Rechazado (es obligatorio) |

Frontend: tests unitarios de `claimsFromMe()`, `terms-acceptance` (resumen
visible, sección por rol, historial paginado), `gatesGuard`,
`accept-terms-page`, interceptor, banner (ambas variantes), panel admin
(incluyendo bloqueo de doble `SCHEDULED` y borrado de borrador),
accesibilidad. `npm run verify` en cada tarea. Agregar también: revisión de
que ningún componente nuevo (F2, F3, F4, F5) tenga copy hardcodeado fuera de
`I18nPort`/`TPipe` (DEC-T16) — se puede chequear a mano en code review, no
hace falta un lint nuevo.

**Prueba manual end-to-end:**
- [ ] Cambiar el idioma de la app (es ↔ en) y verificar que el texto legal
  mismo (no solo los botones) cambia de idioma en el alta, el perfil y el
  gate (DEC-T16)
- [ ] Pedir un locale sin contenido (ej. publicar solo en español, mirar en
  inglés): verificar que se ve el fallback, nunca un texto vacío
- [ ] 2a completo (bootstrap/CLI), con y sin "No acepto" (loop)
- [ ] Versión sin `enforcementDate`: banner simple, sin bloqueo nunca
- [ ] Versión con `enforcementDate` futura: banner con cuenta regresiva, uso
  normal mientras no llega la fecha
- [ ] Adelantar el reloj hasta la `enforcementDate` con sesión abierta: gate se
  activa sin recargar (escenario 6)
- [ ] Cooldown incumplido: `409` con fecha mínima visible
- [ ] Intentar programar una segunda versión mientras hay una `SCHEDULED`: ver
  el error y que hay que cancelar primero
- [ ] `changeSummary` visible antes de expandir, en alta/banner/gate
- [ ] "Retirar mi aceptación" sin gate activo: logout inmediato, loop en el
  próximo login
- [ ] Dejar pasar una versión a `RETIRED`: sigue completa en "Ver versiones
  anteriores"
- [ ] Aceptar, revocar y volver a aceptar: "Mi historial" muestra las tres
  entradas en orden

---

## 9 · Fuera de alcance (confirmado explícitamente)

- **Mailing real** vía el canal de mail de `tpi-notifications` (DEC-T06) —
  issue aparte, para no saturar de correo a toda la base.
- **Registrar el nuevo tipo de notificación en el "trigger catalog" de
  `tpi-notifications`** para que la campana in-app muestre esto (DEC-T15) —
  investigado y confirmado que el mecanismo ya existe y es maduro
  (`user_notifications`, SSE, trigger catalog data-driven), pero darlo de alta
  es trabajo de ese repo, no de este plan. `tpi-users` ya publica el evento
  correcto para cuando se haga.
- **`tpi-backoffice`** — investigado y descartado explícitamente: es un
  backend sin UI (Tema 12, gobernanza de parámetros PAR-01..24 y auditoría de
  sus propias acciones), sin ningún dominio de "documento legal versionable" ni
  un parámetro libre reusable para el cooldown. No hay nada para reusar ahí; el
  cooldown se modela en nuestro propio `legal_settings`.
- **Bloqueo a nivel Gateway** u otros microservicios (DEC-T04).
- **Forzar la lectura completa** del texto (scroll-to-bottom, temporizador) —
  se eligió el resumen de cambios en su lugar (DEC-T09).

## 10 · Verificación final

- Backend: `mvn test` + `mvn verify` (Testcontainers, con atención al
  aislamiento de tests de §8) — B1-B6.
- Frontend: `npm run verify` — F1-F6; prueba manual de los escenarios de §8.
- Ambos repos: rama `feature/terms-of-service` desde `develop`, PR solo cuando
  el usuario lo pida explícitamente. Sin commits ni push sin su permiso en
  ningún momento.

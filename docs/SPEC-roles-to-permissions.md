# Spec — From roles to permissions (permissions front)

## 0. Document control

| Field | Value |
|---|---|
| Status | **Proposal for validation.** Nothing in this document is implemented in `develop`. The starter library exists as a local branch (section 12) |
| Owner | Permissions front (Identity group): `tpi-users`, `tpi-system-compose` (catalogue part), the starter and the frontend part |
| Replaces | Two earlier drafts of this file. The first proposed permissions inside the token, the `X-User-Permissions` header, wildcards and short codes; the second followed the first permissions package but predated the closed decisions and the complement. Appendix D lists what changed and why |
| Source of truth | Three deliveries from 2026-10-16: the permissions package (`contrato-v0.md`, `plan-frente-permisos.md`, reviews `R1-P` and `R2-P`, card `G1`, starter sources and bundle), its updated version (which closed the decisions D-P1, D-P2, D-P3, D-P5 and D-P7) and the **complement** (joint agreement, organization plan, per-repository migration plan, cards `G2` to `G4`, issues, team template, onboarding skill, reviews `R1-O` to `R4-D`, reports `T1` to `T3`, base reports). The joint agreement states that its sections 4.2 and 10 prevail over the rest. Where this file and the contract disagree, the contract wins and the difference is a bug in this file |
| Still missing | `plan-de-compatibilidad.md` and its page `08-compatibilidad.html` (they exist but did not travel in the zips; the permissions front does not need them), HTML pages 02, 03, 04 and 06 with images 05 and 07, base reports `C` and `D`, `n1`, `m1` to `m4`, `build/decisiones.py`, the skills `contratos-api-gateway` and `contratos-kafka` (left out on purpose, they live in the SkillHub catalogue), and the clones of the other services (delivered separately). Names and contacts are not in any document |

### 0.1 Evidence labels

| Label | Meaning |
|---|---|
| **[V]** | Verified by reading code in this workspace. Reference given as `repo/file:line`. The local `tpi-users` checkout is at `c4fc3d5e`; `origin/develop` is at `0bafc7d`. Line numbers may differ by a few lines there |
| **[D]** | Decided in the package, the complement or by the team, not to be reopened |
| **[P]** | Proposal. Needs agreement |
| **[O]** | Open decision or question. Listed in section 21 |
| **[U]** | Not verified: runtime behavior, other teams' code, documents not received |

Nothing here was executed. All findings are static reading, like the package itself.

## 1. Goal and non-goals

**Goal.** Access is decided by configurable **permissions per person**, not by a fixed role. A permission is an action on an entity. People receive permissions through **packs** (named sets), plus individual additions and denials. Each service enforces its own permissions through a shared library (the starter). Users owns who has what; the compose registry owns which permissions exist.

**Non-goals of this front**

- Organizations, entry by slug and the token with `org_id` (organization front). This front depends on them (section 13).
- `ResourceOrgGuard` (contributed by the organization front to the starter).
- Migrating the other services' code. Each service gets its own issues and migrates in a wave (section 20.4); this front delivers the starter, the catalogue and the endpoint.
- Service-to-service scopes and assessment tokens. They keep their own mechanisms.
- Resource-level rules ("is the owner of the attempt", "is teacher of this course"). They stay in each service. The permission says which action; the resource says on what.

## 2. Glossary

| Term | Meaning |
|---|---|
| Platform | What the super-admin operates. Creates organizations and maintains the permission catalogue |
| Organization | A customer of the platform: its `slug`, its users and its separated data. First one: **TUP** (`tup`) |
| Account | A person inside **one** organization. The same human in two organizations is two accounts |
| Subject, Course | Product names for what the code still calls `course_base` and `course_cohort`. Technical names are not renamed |
| Role | A label of the kind of person: `STUDENT`, `PROFESSOR`, `GESTOR`, `ADMIN`. One per account. **It no longer decides access by itself** |
| Permission | An action on an entity, `service.entity.action`. Example `users.whitelist.write` |
| Pack | A named set of permissions. System packs are the same for every organization; each organization can build its own |
| Exception | A permission added to one person (allow) or removed from one person (deny). **Deny wins** |
| Effective permissions | Permissions of the person's packs + added permissions − denied permissions |
| Service scope | A permission between services (`course.enrollment.read`). Unrelated to people's permissions |
| Starter | The shared library that evaluates permissions locally in each service (section 12) |
| Shadow mode | The starter computes both decisions, applies the **role** one and logs differences |
| Support session | A temporary session of a platform account inside one organization, backed by a grant stored in Users (D-O3, section 13.2) |
| ORG_ADMIN, PLATFORM_SUPER_ADMIN | Two of the six factory packs (section 6.4). They are packs, not roles |
| Wave | A group of services migrated together (section 20.4) |

## 3. Decisions already taken

These come from the package, its closed decisions and the complement. They are not reopened here.

| # | Decision | Source |
|---|---|---|
| 1 | **Permissions do not travel in the token, in cookies or in headers.** The JWT of a person keeps its claims and adds `org_id`. Each service asks Users for the effective permissions of the caller and caches the answer | Contract section 1, joint agreement C11 [D] |
| 2 | The role stays as a **label**, one per account. It does not decide access. Packs assigned can be several | Contract section 0, joint agreement C5 [D] |
| 3 | Effective permissions = packs + added − denied. **Deny wins** | Contract section 4, C9 [D] |
| 4 | Permission code: `service.entity.action`, three lowercase parts. **No wildcards and no short codes**, because permissions do not travel in the token | Contract section 3 [D] |
| 5 | Actions: `read` and `write` (write includes create, edit and delete). A third action only where today two roles do different things on the same entity | Contract section 3 [D] |
| 6 | The catalogue lives in `registry/services.yml` of compose, new key `permissions`, **separate from the service-scope catalogue** | Contract section 3 [D] |
| 7 | **D-P1.** `GET /internal/authz/users/{user_id}/permissions` in Users. The gateway exposes it as `/api/users/internal/authz/**`, **only for a service token with scope `users.authz.read` and Users audience**; it rejects account sessions and cookies. The organization front implements the gateway part (O6); this front provides Users, the client and the joint tests. The `platform.*` space is reserved to Users: no service may register a `platform` segment | Plan P (closed decisions, 16/10) [D] |
| 8 | **D-P2.** "Last ORG_ADMIN" = the last active account of the organization that holds the system pack `ORG_ADMIN` and has no denial over its permissions. Removing the pack, blocking, deleting the account or adding a denial that would leave zero is rejected with **409**, inside a transaction that locks the organization. Copying a system pack creates an organization pack that does not count as `ORG_ADMIN`. The exceptional case (an organization with no administrator) is solved by the platform with temporary support access | Plan P [D] |
| 9 | **D-P3.** The SSE notice is **not mandatory** in this delivery. Refresh by focus, 403 and cache expiry is enough: a change takes effect within 60 s at most. If implemented: a `PERMISSIONS_CHANGED` event to each recipient for scope `user`, and a general one per organization for `pack` and `organization` | Plan P [D] |
| 10 | **D-P5.** This delivery includes the API and model of platform permissions and a documented procedure in the runbook (assignment by super-admin API). The platform screen and the denial screen may wait | Plan P [D] |
| 11 | **D-P7.** Reversals, exports and downloads revalidate the actor's permission when enqueuing, when executing and when downloading. If the permission was revoked the job fails with an audited 403 and is not retried. If Users is down those operations are **denied (no cache grace)**; everything else uses the 5-minute grace. Each retry revalidates | Plan P [D] |
| 12 | Event `PERMISSIONS_CHANGED` on topic `users.events`, delivered at least once, consumers idempotent. No `ETag`: the response carries `version` and that is enough | Contract sections 5 and 14 [D] |
| 13 | `capabilities` is its own endpoint: `GET /api/users/me/capabilities` | Contract section 14 [D] |
| 14 | **Starter location.** Directory `authz-starter/` inside `tpi-users`, local branch `feature/authz-starter`, **no new repository**. It is shared by pushing that branch or by the `.bundle`; publishing it as an artifact or pushing the branch to a remote happens only when Ramiro orders it. The line "repositorio propio" in `joint-agreement.md:270` (section 10) is stale: Ramiro reverted that answer | Contract section 14; confirmed by the team and the package author [D] |
| 15 | A resource of another organization answers a generic **404**, equal to a missing resource | Contract section 14 [D] |
| 16 | No data migration: development volumes are wiped. The first organization (TUP) is created by a seed. Migrations may be rewritten instead of expanded | Contract section 9 [D] |
| 17 | Several super-admins may exist; `platform.organization.write` can be granted to platform accounts that are not super-admins | Contract section 2, joint agreement D4 [D] |
| 18 | A service that has not migrated keeps authorizing by role through `X-User-Roles` until phase 7 | Contract section 10 [D] |
| 19 | The gateway does not authorize resources. Each service checks the organization of the resource with the starter (D13, option 2). The gateway keeps only a route-level list of enabled services per organization (D-O2) | Joint agreement, plan O [D] |
| 20 | The actor travels in `X-Delegated-User`, only on calls with a service token (D-O3) | Plan O [D] |
| 21 | The other services migrate **one wave at a time with two independent issues**, one of organization and one of permissions. The Users team writes the issues later | Per-repository plan; team decision [D] |
| 22 | Technical names (`course_base`, `course_cohort`) are not renamed | Contract section 0 [D] |
| 23 | Users adds six administration permissions (`users.organization.read/write`, `users.pack.read/write`, `users.access.read/write`) instead of the `manage` forms of card G1, plus the three the package image omitted (`users.whitelist-requests.read`, `users.staff-invitations.write`, `users.invitations.write`) | Reply of 16/10 [D] |
| 24 | The three person permissions equal to service scopes are renamed: `accounting.balance.*`, `market.listing.*`, `roadmap.advancement.*`. Convention: the entity of a **permission** is singular, a **scope** may be plural; near matches (`backoffice.parameter.read` against `backoffice.parameters.read`, `course.activity.read` against `course.activities.read`) stay | Reply of 16/10 [D] |
| 25 | A permission whose action is not `read` or `write` carries a mandatory `reason` in the registry, validated by the renderer and reviewed in the pull request | Reply of 16/10 [D] |
| 26 | P13 is adjusted: no CI is moved to `develop`; verification is local and the evidence goes in the pull request. The entity → scope matrix of llm, backoffice and notifications is frozen in P0 by this front with those owners | Reply of 16/10 [D] |
| 27 | Starter proposals accepted: validate annotations against the catalogue at startup, a sensitive-operations mode without grace (D-P7), a stable Kafka group id `<app>-authz-<instance>`, an explicit `proxyTargetClass = true` per integration, TTL 60 s and grace 5 min measured under load. Today's `ADMIN` accounts move to packs by explicit assignment, never by automatic promotion to super-admin | Reply of 16/10 [D] |
| 28 | Three platform permissions are added to the Users catalogue: `platform.access.read` and `platform.access.write` (administer the access of platform accounts, which is how D-P5's API assigns platform permissions) and `platform.support.write` (create and revoke support grants). `platform.support.access` means using a grant | Implementation of P5 and of the support adapter, 17/10 [D] |

## 4. Current state (verified)

| Concern | Where | What happens today |
|---|---|---|
| Role definition | `tpi-users/.../users/enums/Role.java` [V] | `enum Role { ADMIN, GESTOR, PROFESSOR, STUDENT }`, one per user (column on `users`) |
| Role in the token | `CredentialServiceImpl` (`List.of(u.getRole())`), `AuthService`, `TokenClaims.forPerson` [V] | Claim `roles`. The token also carries `sid`, `est`, `pwd`, `onb`. Access token lifetime `users.jwt.access-ttl=PT10M` |
| Role change | `UserService.changeRole` [V] | Saves, publishes `ROLE_CHANGED` on `identity.audit.events`, and **closes every session of the target** after commit, because the role lives in the token |
| Gateway | `PrincipalContext`, `IdentityPropagationFilter`, `PrivateRouteGuard` [V] | Reads `roles`, forwards `X-User-Roles`. For a person it requires subject, non-empty roles and cookie. For a service, `roles` containing `MS` and a header token. It does not decide actions |
| Anti-spoofing | `IdentityHeaders.RESERVED` [V] | Eight reserved headers always erased from the client before injecting. `X-Organization-Id` and `X-Delegated-User` are not there yet |
| Identity in Users | `GatewayIdentityFilter` [V] | Builds `Authentication` from `X-*`. Roles become `ROLE_*`; service scopes become bare authorities (`MS` becomes `ROLE_MS`) |
| Enforcement in Users | 28 `@PreAuthorize` in 11 controllers, plus role logic in services [V] | See appendix A for the full inventory |
| Frontend | `PermissionsService.RULES`, `TokenStoreService`, `permission.guard.ts` [V] | A fixed table capability → roles. Roles are built from `/me` (`roles: [me.role]`). The token is not decoded in JS. The table itself says hiding a control is UX, not authorization |
| Catalogue of scopes | `tpi-system-compose/registry/services.yml`, `scripts/render_registry.py` [V] | 12 services (2 platform, 10 business) with `segment`, `team`, `offers`, `needs`. **40 service scopes** today. The renderer validates names, rejects unknown keys, fails when a `needs` is offered by nobody and generates `USERS_SCOPE_CATALOG`, `GATEWAY_ALLOWLIST`, `micros.yml`, `clients.txt` |
| Renderer strictness | `render_registry.py:24-27, 53-75` [V] | Rejects any top-level key other than `platform` and `services`, and any service key not declared. **It does not accept `permissions` yet** |
| Scope catalogue in Users | `ScopeCatalog` [V] | Closed, built from `USERS_SCOPE_CATALOG`. A scope outside it is rejected at issue time |
| Flyway | `tpi-users/src/main/resources/db/migration` [V] | Latest on `origin/develop` is `V105__user_totp.sql`. On `origin/feature/org-events` the organization front owns `V106` to `V110` and `V150` to `V152` (`V153` to `V159` reserved for it), and `docs/organizations/MIGRATIONS.md` of that branch gives the **permissions front `V111` to `V149` and `V160` onward**. Fetch and check `origin/develop` for new versions before writing a migration |
| Events | `KafkaTopicsProperties`, `EventEnvelope`, `AccountEventPublisher` [V] | Topics `users.events`, `identity.audit.events`, `notifications.events`. Envelope has event id, type, version, timestamp, producer, payload. **No `organization_id`** |
| Outbox | `OutboxEvent`, `OutboxClaim`, `OutboxEventPublisher` [V] | Persists payload, topic and key. **Does not persist trace headers**; the publisher calls `kafka.send(topic, key, payload)` |
| Kafka | `tpi-system-compose/docs/kafka-contract.md` [V per R1-P] | `users.events` exists with DLT, auto-create off, 3 partitions, **broker without authentication** |
| CI | `tpi-users/.github/workflows/verify.yml` [V per R1-P] | Verifies pull requests to `main` and `release`, not `develop`. The build of `main` skips tests |
| Admin bootstrap | `AdminBootstrap` [V per R1-P] | Creates one common ADMIN and gives up if it finds any |
| Service-to-service calls | Report `T2` [V per T2] | The normal route is service → gateway → service with a service token (client credentials) carrying audience and scope. The gateway checks that the audience contains the destination host. Persons travel as data (an id in the path or body), not as an authenticated principal, except one backoffice → llm flow that sends `X-Delegated-User` |

Two properties of the current design matter for what follows:

1. The role is resolved in **one place** (token issuance). Under decision 1 nothing is added to the token, so that place stops being where permissions are resolved.
2. There is **no permission table**. What a role may do is spread across annotations in each backend and a table in the frontend.

## 5. Target architecture

```
Browser ── cookie (JWT: sub, roles, sid, org_id…) ──▶ API gateway
   validates signature, audience, session, account and organization state
   erases X-Organization-Id from the client, injects X-User-Id, X-Organization-Id,
   traceparent, X-Request-Id   (X-User-Roles keeps travelling during the transition)
                                   │
                                   ▼
                       Microservice (with the starter)
   @RequirePermission("course.cohort.write")
        │ cached for this user_id (≈ 60 s)? ── yes ──▶ decide
        │ no
        ▼
   GET /api/users/internal/authz/users/{id}/permissions
        (service token, scope users.authz.read, audience Users, through the gateway)
        │                                          ▼
        │                                        Users: packs + extras − denials
        ◀──── { user_id, organization_id, version, permissions[] } ────
   load the row ▶ ResourceOrgGuard (row organization = user organization, else 404)
   service rules (owner, state…) ▶ save ▶ event with organization_id and trace

When someone changes permissions:
   admin ▶ Users saves + audits + outbox ▶ Kafka users.events PERMISSIONS_CHANGED ▶
   every replica of every service drops its cache ▶ next request asks Users again
```

Rules of thumb: the **scope** says which service may ask; the **permission** says which person may act. Hiding a control in the frontend is experience only; the backend validates every request.

## 6. Permission model

### 6.1 Permission code

- Form `service.entity.action`, regular expression `^[a-z][a-z0-9-]*\.[a-z][a-z0-9-]*\.[a-z][a-z0-9-]*$` [D].
- `service` is the `segment` already registered for the service. The `platform` namespace is reserved to Users [D].
- Actions: `read` and `write`. A third action only when roles differ today (examples already found in Users: `users.users.create`, `users.whitelist-requests.resolve`). It carries a mandatory `reason` in the registry (why two roles differ), validated by the renderer and reviewed in the pull request [D, 16/10].
- Changing someone's role is its own entity, `users.roles.write`. It is the action that escalates privilege and must be grantable alone.
- Every permission has a `scope`: `organization` (valid only on resources of the account's own organization) or `platform` (assignable only to accounts without organization) [D].
- `label` and `description` are in Spanish: they are shown on the screen where each organization builds its packs [D].
- **A person permission must not repeat the text of a service scope.** Three proposed codes did; they are renamed (section 8.3). The entity of a permission is singular and a scope may be plural [D, 16/10].

### 6.2 Effective permissions

```
effective(account) = ⋃ permissions(packs of account) ∪ added(account) − denied(account)
```

- **Deny wins** over any pack and any added permission, also when two packs grant the same permission.
- A blocked, deactivated or suspended-organization account has an **empty** set.
- The result carries a `version`, a non-negative integer **per account**, that changes every time the result changes (section 9.4).
- Platform accounts (no organization) can only hold `platform` permissions; organization accounts can only hold `organization` permissions. **What a platform account may do inside an organization during a support session is not defined** (section 13.2, S1).

### 6.3 Rules that apply to every change [D]

- **Nobody grants what they do not have** (anti-escalation). This includes building a pack, assigning a pack, adding a permission and **removing a denial**, and editing a pack that is already assigned.
- Every change of a pack, an added permission or a denial is **audited**: who, to whom, when.
- The **last `ORG_ADMIN`** of an organization cannot be removed or blocked (rule of D-P2, section 6.5). System packs cannot be emptied.
- A permission of an organization is never valid on resources of another.
- An organization builds its own packs only with `organization`-scope permissions that the creator already holds; the catalogue is single and the same for every organization (joint agreement D2).

### 6.4 Packs

| Pack | Kind | Purpose |
|---|---|---|
| `STUDENT`, `PROFESSOR`, `GESTOR`, `ADMIN` | System template | The four current roles, seeded to give **exactly today's access** |
| `ORG_ADMIN` | System template | Administers one organization (users, packs, assignments) |
| `PLATFORM_SUPER_ADMIN` | System template | Platform operator. Includes `platform.organization.write` |

Contents of the Users permissions in each pack (definitions in `FactoryPack`, branch `feature/permission-packs-core`):

| Pack | Users permissions |
|---|---|
| `STUDENT` | none |
| `PROFESSOR` | `users.users.read`, `users.whitelist-requests.write` |
| `GESTOR` | the matrix of section 8.1: eight permissions |
| `ADMIN` | the matrix of section 8.1: **12** permissions, everything but `users.whitelist-requests.write` (only a professor could ask for a whitelisting) |
| `ORG_ADMIN` | the 12 of `ADMIN` plus `users.organization`, `users.pack` and `users.access`, each `read` and `write`: **18**. This is our reading of the contract's "administers one organization"; confirmed by the user on 17/10 and changeable later |
| `PLATFORM_SUPER_ADMIN` | `platform.organization.write` and `platform.support.access` |

Invariants to design and test (P2, P3a):

- System templates are managed by the platform and cannot be emptied. They hold no `platform` permission except `PLATFORM_SUPER_ADMIN`.
- Each organization gets its own **copy**: unique identity and key within the organization, and independent membership of permissions. Editing a template or a copy never changes another copy.
- A pack of another organization cannot be assigned (`pack.organization_id` must be null for a system pack or the user's organization). A tenant account never receives a `platform` permission.
- The initial assignment is fixed on **every** creation path (registration, invitation, bootstrap).
- `ORG_ADMIN` and `PLATFORM_SUPER_ADMIN` are **not** new roles, and `ADMIN` is **not** automatically promoted to super-admin: the current ADMIN becomes administrator of the first organization (joint agreement C13).
- Platform bootstrap is explicit and separate from the TUP admin; it must not rely on today's `AdminBootstrap`, which stops at the first ADMIN it finds.
- `platform.organization.write` may also be granted loose or in another pack to platform accounts that are not super-admins [D]. The authority to suspend and reactivate an organization is a separate operation: `platform.organization.write` alone does not grant it (task O4b).

### 6.5 "Last ORG_ADMIN" (D-P2, decided)

The rule is the one of decision 8. Implementation notes:

- The check must be **transactional and concurrent-safe**: the transaction locks the organization, so two administrators removing or blocking each other at the same time cannot leave it without one. Today's equivalent for people is `repo.lockActive(Role.ADMIN)` in `UserService`.
- It covers every operation that can leave zero: removing the pack, blocking, deleting, **adding a denial**, and editing an assigned pack, plus removing a denial's counterpart.
- The answer is `409`.
- A pack copied from the system pack does not count as `ORG_ADMIN`, so copying cannot be used to dodge the rule.

## 7. Permission catalogue (compose)

### 7.1 Declaration

In `registry/services.yml`, next to `offers` and `needs` [D]:

```yaml
services:
  course-service:
    segment: course
    permissions:
      - code: course.cohort.read
        label: "Curso: ver"
        description: "Ver cursos, su padrón y sus contenidos"
        scope: organization        # organization | platform
      - code: course.cohort.write
        label: "Curso: crear y editar"
        description: "Crear, editar, activar y archivar cursos"
        scope: organization
```

A permission whose action is not `read` or `write` also needs `reason: "..."`, a non-empty text saying why two roles differ today.

### 7.2 Validation by the renderer [P, from R1-P.4 and R2-P.5]

- Known keys only, in **both** sections: `PLATFORM_KEYS` and `SERVICE_KEYS` (today they differ, `render_registry.py:24-27`).
- Code form (6.1), no duplicates, no wildcard, `scope` in the allowed set, `label` and `description` present.
- The code's first part must be the `segment` registered for **that** service. The `platform` space is reserved to Users: no other service may register it [D].
- **No code may equal a service scope** of `offers` (cross-catalogue check; section 8.3).
- A third action (anything but `read` or `write`) must carry a non-empty `reason` [D, 16/10]; the pull request review still decides whether it is justified.
- Deterministic output; `--check` passes in CI of compose.
- The catalogue is generated **apart** from `USERS_SCOPE_CATALOG`. A service must never be able to request a permission meant for people.
- Every team edits the same file: **one pull request per team, rebased before merging** (per-repository plan, step 9).

### 7.3 Delivery to Users (P1, P2c)

Generating the file does not mean Users receives it. Today Users loads `platform.env`, but its mounted volumes are JWT keys and healthcheck tools. The plan must define:

- How the generated artifact reaches Users (a mounted file or a property), with a **version or hash**.
- What Users does if the file is missing, invalid or if a permission was removed.
- **Users does not become ready with an invalid catalogue.** Readiness includes loading and validating it.
- A new permission needs a Users **redeploy** (read at startup). Creating packs and assigning existing permissions does not.

### 7.4 Registry facts [V]

12 services are registered today: `users-service`, `notifications-service` (platform) and `course`, `llm`, `theoretical-challenge`, `accounting`, `sandbox`, `practical-challenge`, `engine-challenge`, `roadmap`, `backoffice`, `market` (services). Each has a `team`. Users offers 10 scopes; the other services offer between 1 and 6.

## 8. Initial catalogue for Users

### 8.1 Derived from today's annotations [V]

Role sets come from the `@PreAuthorize` of each controller. `ADMIN_OR_MANAGER` is the constant `hasAnyRole('ADMIN','GESTOR')` in `WhitelistController`. This is a **proposal for P0**, to be validated by the owner of each endpoint.

| Entity | Permission | Endpoint | Held today by |
|---|---|---|---|
| users | `users.users.read` | `GET /users` | ADMIN, GESTOR, PROFESSOR |
| users | `users.users.write` | `DELETE /users/{id}` (deactivate) | ADMIN, GESTOR |
| users | `users.users.create` | `POST /users` | ADMIN |
| roles | `users.roles.write` | `PATCH /users/{id}/role` | ADMIN, GESTOR |
| whitelist | `users.whitelist.read` | `GET /whitelist` | ADMIN, GESTOR |
| whitelist | `users.whitelist.write` | `POST`, `DELETE /whitelist` | ADMIN, GESTOR |
| whitelist requests | `users.whitelist-requests.write` | `POST /whitelist/requests` | PROFESSOR |
| whitelist requests | `users.whitelist-requests.read` | `GET /whitelist/requests` | ADMIN, GESTOR |
| whitelist requests | `users.whitelist-requests.resolve` | `PATCH /whitelist/requests/{id}` | ADMIN, GESTOR |
| staff invitations | `users.staff-invitations.write` | `DELETE /staff-invitations/{id}`, `POST …/resend` | ADMIN, GESTOR |
| invitations | `users.invitations.write` | `DELETE /invitations` | ADMIN |
| access history | `users.access-history.read` | `GET /users/{id}/access-history` | ADMIN |
| audit | `users.audit.read` | `GET` audit | ADMIN |

Factory pack matrix (what each template holds so that access stays identical):

| Permission | STUDENT | PROFESSOR | GESTOR | ADMIN |
|---|:-:|:-:|:-:|:-:|
| `users.users.read` | | ● | ● | ● |
| `users.users.write` | | | ● | ● |
| `users.users.create` | | | | ● |
| `users.roles.write` | | | ● | ● |
| `users.whitelist.read` | | | ● | ● |
| `users.whitelist.write` | | | ● | ● |
| `users.whitelist-requests.write` | | ● | | |
| `users.whitelist-requests.read` | | | ● | ● |
| `users.whitelist-requests.resolve` | | | ● | ● |
| `users.staff-invitations.write` | | | ● | ● |
| `users.invitations.write` | | | | ● |
| `users.access-history.read` | | | | ● |
| `users.audit.read` | | | | ● |

The package's own example image lists ten of these thirteen. It omits `users.staff-invitations.write`, `users.invitations.write` and `users.whitelist-requests.read`; they are **approved** (decision 23).

Approved for administration (decision 23), none held by a role today: `users.organization.read`, `users.organization.write`, `users.pack.read`, `users.pack.write`, `users.access.read` and `users.access.write` (assign packs, add extras, add or remove denials, always under the anti-escalation rule), plus the platform ones `platform.organization.write` and `platform.support.access`. The full proposal is in `docs/P0-permission-catalogue.md`.

Not yet derived: the contents of `ORG_ADMIN` and `PLATFORM_SUPER_ADMIN`, and controllers not reviewed here (for example parts of notification preferences).

### 8.2 What is not a permission

- **Own data**: `/me`, avatar, banner, profile details, notification preferences, own access history, the mini profile card. Authentication is enough (`principal.isPerson()`). Ownership is a property of the data.
- **Service scopes**: `users.assets.write`, `users.roster.read`, `users.directory.search`, `users.identity.lookup`, `users.directory.by-ids`, `users.profile.read`, `users.git-author.read`, `users.legajo.read`, `users.notification-preferences.read`, `users.assessment.issue`. They keep `@PreAuthorize("hasAuthority(...)")` and `ROLE_MS`.
- **Resource rules that stay in Users** (see appendix A): who may act on whom by role label (for example "a GESTOR only moves people between PROFESSOR and GESTOR", "nobody changes their own role", "the last ADMIN is protected"), the row filtering of listings by role, and the STUDENT rejection of `GET /profile/{id}` (CA2 of US #224). The permission lets someone call the endpoint; these rules decide whether this particular change is allowed. Moving CA2 to permissions must preserve its behavior.
- **Role as data**: registration, invitations and account recovery use the role label to decide the flow. The contract keeps the role for that.

### 8.3 Naming problems closed in P0 [D, 16/10]

- Card G1 proposed `users.user.read`, `users.organization.manage` and `users.pack.manage`. `manage` is neither `read` nor `write`: replaced by the six administration permissions of decision 23.
- **Three proposed person permissions were the same string as an existing service scope** [V, cross-check of the plan against the compose catalogue]. They are renamed (decision 24):

| Was | Existing service scope of | Now |
|---|---|---|
| `accounting.account.read` / `.write` | accounting | `accounting.balance.read` / `.write` |
| `market.catalog.read` / `.write` | market | `market.listing.read` / `.write` |
| `roadmap.progress.read` / `.write` | roadmap | `roadmap.advancement.read` / `.write` |

  The catalogues are separate, so nothing broke at runtime, but logs, docs and the two catalogues became ambiguous. The renderer now rejects any person permission equal to a scope in `offers` (7.2), implemented in `tpi-system-compose`.
- **Near-duplicates that differ by one letter stay:** `backoffice.parameter.read` against the scope `backoffice.parameters.read`, and `course.activity.read` against `course.activities.read`. Convention: the entity of a permission is singular, a scope may be plural.
- The plan's per-service lists still carry stale forms in the pages not received (for example notifications `...templates.manage`, backoffice four-part `backoffice.platform.organization.manage`). The plan text already uses `notifications.template.write` and `notifications.trigger.write`.
- The entity → scope matrix of llm, parameters and notification templates, whose cards contradict each other, is frozen in P0 by this front with the owners of llm, backoffice and notifications (decision 26).

## 9. Users: endpoint, version and audit

### 9.1 Effective permissions endpoint

`GET /internal/authz/users/{user_id}/permissions` in Users, exposed by the gateway as `/api/users/internal/authz/users/{user_id}/permissions` (D-P1, decision 7).

```json
{ "user_id": "…", "organization_id": "…", "version": 17,
  "permissions": ["course.cohort.read", "course.cohort.write"] }
```

- Access: service token with scope `users.authz.read` and Users audience. Users **offers** the scope and each consuming service declares it in `needs`. A person token or cookie is rejected. Assessment tokens do not pass here.
- Follows the pattern of `GET /profile/{id}/git-author`: `@PreAuthorize("hasRole('MS') and hasAuthority('users.authz.read')")` [V pattern, `UserController:174`].
- Blocked, deactivated or suspended-organization account: `permissions` empty. Unknown account: `404`. Without the scope: `403`. A gateway-level `401` for an invalid session stays as is.
- `organization_id` is `null` for a platform account **outside a support session** (S1).
- No `ETag`: `version` is enough [D].
- Only person accounts are answered; service and assessment identities stay out (joint agreement C16).

### 9.2 Capabilities for the frontend

`GET /api/users/me/capabilities` returns `{ "user_id", "organization_id", "version", "permissions": [] }` [D]. It is the **same calculation** as the internal endpoint, informative only: never a source of authorization. They share data but not authentication rules: the internal one checks scope, audience and answers 404 for unknown accounts; capabilities uses the caller's own session.

### 9.3 One transactional core

A single internal calculation serves both APIs and a **common transactional interface** for: administration changes (P5), account block, deactivation and reactivation, organization suspension, and catalogue reconciliation [R2-P.7]. Every effective change must, **in the same commit**:

1. increase the account's observed `version`;
2. write the outbox row;
3. write the audit row.

A change to a pack invalidates **all** its affected accounts. A rollback publishes nothing; a commit is recoverable. Never return a new list with an old version.

### 9.4 Version semantics

`version` is per account and advances whenever the effective result changes: edit of an assigned pack, assignment, added permission, denial, account state, organization state, or a catalogue change that alters what a pack means.

### 9.5 Audit of mutations (P4t)

Who, to whom, organization or scope, pack or permission, operation, before and after or version, time, `trace_id` and `request_id` [D]. Published through the outbox with the same headers. Today the outbox **does not persist** trace headers; a single owner (organization task O5) must add the migration, entity, claim, repository and publisher change, and P4t builds on it rather than reimplementing it [R1-P.10, R2-P.5].

### 9.6 Administration API (P5) [implemented 17/10, branch `feature/permission-packs-core`]

Any signed-in person may call these routes; each operation checks the permission it needs and the rules of the model. Paths are under `/api/users`.

| Route | Needs | What it does |
|---|---|---|
| `GET /permissions/catalogue` | `users.pack.read`, `users.access.read` or `platform.access.read` | Permissions of the scope the caller administers, with Spanish label and description |
| `GET /packs` | `users.pack.read` | System packs and the organization's own |
| `POST /packs` | `users.pack.write` | Builds a custom pack (the caller must hold every permission in it) |
| `POST /packs/{id}/copy` | `users.pack.write` | Copies a pack; the copy is custom and never counts as `ORG_ADMIN` |
| `PUT /packs/{id}/permissions` | `users.pack.write` | Replaces the permissions of a custom pack; every holder gets a new version and one pack event is written |
| `DELETE /packs/{id}` | `users.pack.write` | Deletes a custom pack nobody holds |
| `GET /access/{userId}` | `users.access.read` (`platform.access.read` for a platform account) | Packs, added permissions and denials of an account |
| `PUT` / `DELETE /access/{userId}/packs/{packId}` | `users.access.write` (`platform.access.write`) | Gives or takes a pack |
| `PUT /access/{userId}/permissions/{code}` body `{"effect":"ALLOW"\|"DENY"}` | same | Adds or denies a permission |
| `DELETE /access/{userId}/permissions/{code}` | same | Removes the mark; removing a denial is checked as a grant |

Answers: a broken rule has its own `type`. Escalation, `403 permission-escalation`; an unknown code, `422 unknown-permission`; a permission or pack of the wrong scope, `422 permission-wrong-scope`; the last administrator, `409 last-org-admin`; a clash (duplicated key, pack still assigned), `409 permission-conflict`; a missing permission, `403 access-denied`; a missing resource or one of another organization, the same generic `404 route-not-found`.

## 10. Event `PERMISSIONS_CHANGED`

- Topic `users.events` (`users.kafka.topics.users-events`) [V], existing envelope with `event_type` = `PERMISSIONS_CHANGED` [D].

```json
{ "event_id": "…", "event_type": "PERMISSIONS_CHANGED", "event_version": 1,
  "timestamp": "2026-10-16T12:00:00Z", "producer": "tema-01-users-service",
  "payload": { "scope": "user", "user_id": "…", "organization_id": "…" } }
```

| `scope` | Fields | What a service does | Typical cause |
|---|---|---|---|
| `user` | `user_id` | Drops that entry from its cache | Assigning or removing a pack of one person, an added or denied permission, blocking one account |
| `pack` | `pack_id` | Drops its **whole** cache (a service does not know who holds each pack) | Editing a pack |
| `organization` | `organization_id` | Drops its whole cache | Suspension or reactivation of an organization (joint agreement C15) |
| `all` | none | Drops its whole cache | Change of the catalogue or of a system pack |

- Written to the outbox **in the same transaction** as the change (AGENTS rule 8), dispatched by the poller.
- Delivered at least once. Duplicates must be harmless.
- **Every replica must receive every event**, because each replica has its own in-memory cache. A single consumer group shared by replicas would deliver to only one of them. Each replica needs a unique group id.
- **D-O5:** the current network protection of Kafka is accepted for this delivery (no ACL per producer or consumer). The compensation is that the envelope carries `organization_id` and each consumer validates it. Authentication and ACL are a later improvement, outside the two batches.
- Trace correlation goes in Kafka **headers**, not in the envelope. Users' publisher does not send them today.
- The envelope change toward `organization_id` is versioned **per flow and only after the compatible readers are deployed** (task O5); several readers reject a version other than 1 today.

## 11. Gateway and transport of the internal endpoint (D-P1, decided)

The gateway forwards `/api/users/**` without rewriting [V, `AllowlistRouteLocator:157-173`], and Users trusts identity only from gateway headers [V, `SecurityConfig`]. D-P1 decided the first of the three options studied:

| Option | Path | Decision |
|---|---|---|
| **A** | `/api/users/internal/authz/users/{id}/permissions` through the gateway, service token | **Chosen.** Same pattern as service-to-service calls today. The contract and every client use this path. Persons, sessions and cookies are rejected explicitly |
| B | Literal `/internal/authz/...` with a specific authenticated gateway route | Not chosen |
| C | Direct call between services through discovery, bypassing the gateway | Not chosen: Users trusts identity only from gateway headers |

Tests required (P4r): correct scope, missing scope, wrong audience, person and assessment callers.

The gateway change belongs to the **organization front** (task O6 with P4r). This front provides Users, the client and the joint tests.

The gateway work for this front stays small and **does not add permissions to anything it forwards**: keep `X-User-Roles` during shadow, keep treating scopes and assessment by their own mechanisms. `X-Organization-Id` is added to `RESERVED` by the organization front, and `X-Delegated-User` handling is part of D-O3.

## 12. The starter

### 12.1 What it is

An independent Java 21 Maven library for servlet/MVC services, directory `authz-starter/` in `tpi-users`, branch `feature/authz-starter`. It evaluates effective permissions locally and isolates resource organizations. It is **not** a module of the Users build. In the delivered bundle it was 39 files, 2443 lines, 2 commits (`5a94c167` and `3904532c`) by the Identity group, based on `0bafc7d`; on `feature/permissions` it carries one more commit of ours (startup validation and the sensitive mode, section 12.9). **Never pushed to a remote and not in `develop`** (decision 14). It is shared by pushing the branch or by the `.bundle`.

**Verified here:** the bundle verifies (requires `0bafc7d`), contains only `authz-starter/`, is byte-identical to the directory delivered, and its commit messages carry no tooling attribution (AGENTS rule 0).

**Tests (17/10):** run with Maven against Maven Central from a sparse worktree of the branch: 127 tests, 0 failures, 0 errors, 0 skipped, which matches what the package claims. With our additions it has 134, all passing. The sparse checkout is needed on Windows because the repository's `docs/java_doc` paths are too long to check out whole.

### 12.2 Annotation and modes

```java
@RequirePermission(value = "course.cohort.write", legacyRoles = {"PROFESSOR", "GESTOR"})
```

| Mode | Decision applied | Also does |
|---|---|---|
| `off` | The legacy role decision, without asking for permissions | Logs the decision |
| `shadow` | The legacy role decision | Computes the permission decision, logs `authz.shadow.diff` only when they differ |
| `on` | The permission decision | Ignores legacy roles |

- `legacyRoles` is any-match; an empty list means "any valid person". A host `LegacyAuthorization` bean can mirror a complex existing policy.
- `sensitive = true` marks a reversal, an export or a download: with Users unreachable it denies without the stale grace (D-P7). The service still revalidates when a queued job executes and when its result is downloaded.
- With `authz.catalog-path` every code is checked against the catalogue at startup (N8).
- The migrated endpoint's old person-role annotation must be **replaced** by `legacyRoles`; keeping an independent `@PreAuthorize` role restriction would keep restricting `on` mode.
- The advisor is ordered before the default method-security advisor so that shadow observes the role decision.
- Service and assessment principals bypass person permission evaluation and stay under the host's scope policy. A missing or unknown principal type **denies**.

### 12.3 Cache and failures

| Situation | Result |
|---|---|
| Entry younger than TTL (default `60s`) | Served from cache |
| Entry at exactly TTL | Refreshes |
| Users answers | Stored; coalesced per user (single flight) |
| Users fails (I/O, timeout, 5xx, malformed body) and entry age `< TTL + stale-grace` (default 5 min) | Uses the stale entry |
| Same failure, no entry or age ≥ grace | **Denies** (`users_unavailable` or `cache_expired`) |
| Users answers 4xx (including 401, 403, 404, 429) | **Definitive rejection**: discards the entry, denies, no stale fallback |
| Invalidation while a load is in flight | That response is discarded and the request denies with `cache_invalidated`; the next one reloads |
| Snapshot of another user, or organization different from the header's | Denies |

- Bounded LRU (`authz.cache.max-entries`, default 10 000). Failed lookups are never negatively cached. A `ReentrantLock` avoids pinning virtual threads.
- Consequence to accept consciously: if Users is down **and** an invalidation was missed, a revoked permission can keep working up to `TTL + stale-grace` (about 6 minutes by default).
- **Sensitive operations (D-P7) are stricter:** with Users down they are denied without grace. The starter has no such mode today; it applies the same grace to everything. That is a gap to close in P6 [P].

### 12.4 Organization guard

`ResourceOrgGuard.require(resourceOrganizationId)` runs in **every** mode. The argument comes from the persisted row, never from the body, query or path. A different organization, missing context or missing row organization produces the generic 404. A platform account (no organization) passes only through a `SupportAccessChecker` bean that validates a current, justified, audited `platform.support.access` grant; the default denies. Holding an ADMIN role never bypasses it.

The 404 must be **indistinguishable** from the host's own missing-row response (status, type, content type and complete JSON). Each service must provide an `AuthzProblemFactory` that delegates to the same problem builder as its missing-row handler, and add an MVC regression comparing both.

### 12.5 Logging

One `authz.decision` event per evaluated rule or guard, with eleven fields: `trace_id`, `request_id`, `user_id`, `organization_id`, `permission`, `decision`, `reason_code`, `mode`, `source`, `permissions_version`, `cache_age_s`. `authz.shadow.diff` adds `role_decision` and `permission_decision`. Sources: `users`, `cache`, `stale_cache`, `deny_no_source`. Never tokens, cookies, Authorization, email, name, IP, bodies. Organization denials log only the caller's organization.

### 12.6 Configuration

| Property | Default |
|---|---|
| `authz.mode` | `off` |
| `authz.cache.ttl` | `60s` |
| `authz.cache.stale-grace` | `5m` |
| `authz.cache.max-entries` | `10000` |
| `authz.users-base-url` | unset |
| `authz.connect-timeout`, `authz.read-timeout` | `500ms`, `2s` |
| `authz.headers.*` | `X-Principal-Type`, `X-User-Id`, `X-Organization-Id`, `X-User-Roles`, `X-Request-Id`, `traceparent` |
| `authz.kafka.enabled`, `.topic`, `.group-id`, `.auto-startup` | `false`, `users.events`, unset (required, unique per replica), `true` |

### 12.7 Integration checklist for a service

1. Add the dependency and `aspectjweaver`; supply Spring Boot, MVC/AOP, Servlet, SLF4J 2 and Jackson 3.
2. Provide a `ServiceTokenProvider` (token with Users audience and scope `users.authz.read`; never a person's credential) and `authz.users-base-url` pointing at the gateway route of decision 7.
3. Declare the permissions in `registry/services.yml` and `users.authz.read` in `needs`.
4. Annotate endpoints with `@RequirePermission(..., legacyRoles = ...)`, removing the old role annotation.
5. Pass the row's organization to `ResourceOrgGuard`; align the 404.
6. Enable Kafka invalidation with a unique group id per replica.
7. Run in `shadow`, review `authz.shadow.diff`, then `on`.
8. Run the service's equivalence matrix (section 19).

### 12.8 Users itself

Users supplies a **local** `PermissionSource` (its own calculation) and excludes its internal endpoint from the interceptor, so it never calls itself over HTTP.

### 12.9 Review findings on the starter [static reading]

These are not in the package's notes.

- **Closed 17/10 (N8).** The permission format used to be validated only at call time, so a typo became a 500 on the first request. `AnnotationValidator` now checks every `@RequirePermission` when the application starts: three lowercase parts and, with `authz.catalog-path`, declared in the generated catalogue; a wrong one stops the boot.
- `@EnableAspectJAutoProxy(proxyTargetClass = true)` is forced on the host. It changes proxying for the whole application. Final classes and methods are outside enforcement, as the README states.
- Self-invocation, manually built objects and non-public methods are not covered. This is documented.
- Kafka: the group id must be unique per replica. A stable id (for example `app-authz-<instance>`) resumes from committed offsets after a restart; a random id leaves orphan groups. Pick a convention (N10).
- Compatibility baseline is Spring Boot 4.0.0; Users is on 4.1.1 and accounting on 4.0.0 [V per R1-P]. A compatibility matrix of every consuming service is still missing (R2-P.8).
- The starter does not implement support-grant persistence, TTL, justification or audit; the integration owns them (task O20 makes Users the persistent authority of the grants).
- **The starter and the support session (D-O3) do not fit yet** (S1, section 13.2): the evaluator compares the snapshot's organization with the header's, and a support session carries a granted organization while Users answers `null` for a platform account.
- **Closed 17/10 (S4).** There was no mode for sensitive operations (D-P7). `@RequirePermission(sensitive = true)` now denies at once with Users unreachable and never uses the stale grace; fresh entries younger than the TTL still serve.
- Request ids chosen by the client may resemble names or IPs; whether the privacy ban covers them is an open question with the gateway.

## 13. Interplay with the organization front

### 13.1 What this front needs

| This front needs | Provided by | Task |
|---|---|---|
| Organization on accounts (`users.organization_id`, mandatory for tenant accounts, `NULL` only for platform accounts) | Organization front | O1 |
| Claim `org_id` in the token, header `X-Organization-Id` (erased from the client even on public routes, then injected from the validated claim) and the route of the internal endpoint | Organization front | O6 |
| `ResourceOrgGuard` inside the starter | Organization front | O12 |
| Single owner of outbox, trace persistence and events per flow | Organization front | O5 |
| Frontend routes `/o/:slug/…`, session and organization state | Organization front | O8, O9 |
| Protocol for callers and persistent support grants | Organization front | O20 |

Agreed order in Users: **O22 → P2m → O1 → P2**. P2 is designed in parallel and integrated after O1; the organization is mandatory for tenant accounts, and only platform accounts accept `NULL`. A transient model with an optional organization must not be integrated.

**State (17/10) [V].** O1 is delivered and pushed: `2026-P4-BE/tpi-users`, branch `feature/org-events`, 5 commits over `329915e4` (206 files, +9,889 / -2,972). It contains the commits first reported as `feature/org-model` (`c57fe320`) and `feature/org-entry` (`143dfbd4`), which are not branches on the remote, plus `3aca40ec` and `c3280c2b` (organization events and support grants, including O5, the outbox correlation context). The first check on 17/10 found nothing because the branch had not been fetched. `develop` has moved since (`d040b8d4`); the organization front relocates its branch. Our Users branches are rebased on it. The organization front also does O6 (gateway route) and O12 (`ResourceOrgGuard`) and will say when they are pushed; it asks this front for P3a, P5, P8 and the support permissions of the catalogue, which block its O4a, O4b, O10, O21 and the permissions part of the seed. Its tests are isolated; nothing was tested with gateway, users and frontend integrated.

### 13.2 Decisions of the organization front [D]

| Decision | Content |
|---|---|
| **D-O1** | Platform accounts enter through `/platform/login` (namespace `platform`, no slug, no organization). OTP, reset and restore use that namespace with their own Redis keys. A platform session that opens `/o/:slug` gains no organization context: the frontend sends it to `/platform`. To act inside an organization it uses temporary support access (D-O3). Organization login without a slug is rejected |
| **D-O2** | Closed by default. The gateway holds a list of **enabled services per organization, at route level** (it looks at no resources or bodies). TUP starts with everything enabled; a new organization only sees the services that closed their organization issue and signed the cross matrix. Events carry `organization_id` and a non-enabled service does not process them for that organization. The second organization opens when the services it needs are enabled |
| **D-O3** | The actor travels in `X-Delegated-User` **only on calls with a service token**; the gateway keeps erasing any identity header the client sends. The destination requires the scope and, if the action is attributed to the person, the actor's permission in Users. **Temporary support:** a grant stored in Users (platform person, organization, reason, maximum 8 h, audited); while it is valid the person's token carries the granted `org_id` and the mark `support`; without a valid grant, 404 |
| **D-O4** | The live state of an organization lives in Redis, which the gateway already queries per session. Accepted latency: that of the session cache (about 3 s). Suspending revokes sessions and refresh families; reactivating requires a new login |
| **D-O5** | The current network protection of Kafka is accepted for this delivery; compensation: `organization_id` in the envelope, validated by each consumer. ACL and authentication later |
| **D-O6** | Public bootstrap `GET /api/users/public/organizations/{slug}` with `slug`, `name`, `logo_url`, `primary_color`, access methods and whether self-registration is allowed. An unknown slug answers 404 with the same shape as a suspended one. Brand per organization; theme and language global per person |

**S1: permissions of a support session [confirmed by the organization front on 17/10].** A platform account may only hold `platform` permissions, so inside the organization a support session would have **no organization permission** and every `@RequirePermission` would deny. In addition the starter compares the snapshot's organization (`null` for a platform account) with the header's (the granted one) and would answer `organization_mismatch`. Options were:

| Option | What the session may do | Risk |
|---|---|---|
| **A** | Read-only: the `read` permissions of the granted organization while the grant is valid | Low |
| B | Everything an `ORG_ADMIN` of that organization may do | High |
| C | What each grant says, with a cap | More to build |

Decision (17/10): **A**, consistent with joint agreement D1 ("only management by default; support access to data is temporary, with a reason and audited"). While a grant is valid Users answers for that person `organization_id` = the granted organization and only the read permissions of that organization. The mark is already defined: D-O3 says the token of a support session carries the granted `org_id` and the mark `support`. **The starter does not need to read that mark**: the gateway sends the granted organization in `X-Organization-Id` and Users, which stores the grant, answers from it. The "read only" limit is enforced by Users with its grant. The organization branch already has the boundary `SupportGrantPermissionChecker` (`requireManage` and `requireUse`), closed by default until this front supplies the adapter.

## 14. Callers

The general rule: **the scope says which service may ask; the permission says which person may act** [D].

| Caller | Credential | Organization comes from | What is evaluated | What it keeps when enqueuing |
|---|---|---|---|---|
| Person direct | Session validated by the gateway | `org_id` of the token, `X-Organization-Id` | Person's permission + organization of the row | If it becomes a job: `actor_user_id`, `organization_id`, resource ids, idempotency key |
| Service on behalf of a person | Service token (scope + audience of the destination) | The row of the resource | Scope **and**, if the action is attributed to the person, the actor's permission in the owning service | `actor_user_id`, `organization_id` |
| Autonomous service | Service token | The row | Scope and the service's rules | `organization_id`, resource ids |
| Event consumer or async job | The service's own credential; never the originator's JWT | Saved at enqueue or in the envelope | Scope; the actor's permission is validated when enqueuing (and again when executing and downloading for sensitive operations, D-P7) | `organization_id`, `actor_user_id` if attributed |
| Desktop or assessment | Assessment token per attempt | The attempt | Assessment scopes and attempt validity | `organization_id` of the attempt |

How the actor travels is decided (D-O3, `X-Delegated-User`). Today the gateway does not forward `on_behalf_of` and erases `X-User-Id`, except an exception from backoffice to llm [V per T2]. Starter behavior: service and assessment principals bypass person evaluation.

## 15. Frontend

### 15.1 Capabilities state (P8)

- In memory only: **never** in a cookie, `localStorage` or the JWT. States `loading`, `ready`, `error`. Holds permissions, `version` and organization. Cleared on logout and organization change.
- Route guard by permission that **waits** for the load (today's `permission.guard.ts` decides synchronously). A directive to hide (`*appIfPermission`) or disable with an explanation (`[appPermissionDisabled]`).
- Refresh, **deduplicated**, on: login, session restore, tab focus after a while, after an action that changes permissions, on a `403` (once, without retrying the mutation and without closing the session), and on expiry. Late responses of a previous identity are discarded.
- `403`: "No tenés permiso para esta acción", session stays. `404` for another organization: the neutral "no encontramos lo que buscabas" screen.
- Local state per account uses the key `tpi:o:<organization_id>:u:<user_id>:<feature>:<key>`, deleted on logout or organization change.
- Hiding a control is experience only; the backend validates always.

### 15.2 Migration of `PermissionsService.RULES`

Current table [V, `permissions.service.ts`] and its target. Rows for services other than Users depend on each owner's catalogue.

| Capability today | Roles today | Target permission(s) | Owner |
|---|---|---|---|
| `requestWhitelist` | PROFESSOR | `users.whitelist-requests.write` | Users |
| `manageUsers` | ADMIN, GESTOR | `users.users.read` and `users.users.write` | Users |
| `createUsers` | ADMIN | `users.users.create` | Users |
| `manageWhitelist` | ADMIN, GESTOR | `users.whitelist.read` / `write`, `users.whitelist-requests.read` / `resolve` | Users |
| `editGlobalConfig` | ADMIN | backoffice parameters, `platform` or `organization` scope to be defined | Backoffice [U] |
| `authorChallenges` | PROFESSOR | challenges service | Challenges [U] |
| `manageCourseCatalog`, `editCourseCatalog` | PROFESSOR / PROFESSOR, GESTOR, ADMIN | course | Course [U] |
| `viewIaGovernanceAlerts` | PROFESSOR, ADMIN | llm | LLM [U] |
| `viewTeacherPanel` | ADMIN | course or backoffice | [U] |
| `viewOwnInventory`, `viewOwnAttempts` | STUDENT | own data of accounting, engine; probably not permissions | [U] |
| `viewAttemptEvidence` | PROFESSOR | practical | Practical [U] |
| `listOwnCohorts`, `pickTeacherPanelCourse`, `readCohortById` | various | course | Course [U] |

`canEditUser` and `assignableRoles` are resource rules and stay as logic (role label hierarchy).

### 15.3 Scope of the work

A broad search of the current frontend finds role readers in at least **67 files** (a loose pattern: role comparisons, `hasAnyRole`, `isAdmin`, `roles()`); the package quotes 29 files from another commit. Neither is an acceptance criterion: P8 must re-inventory on the integrated branch and count **behavior, not files**. The role may still be displayed as a label.

### 15.4 Tasks

- **P8 tanda 0 (Users and platform):** replaces the capability table and the role readers of the Users and platform screens; waits for no other service. Later tandas follow each service's own migration.
  **Milestone [D, accepted 16/10; from R4-D.4]:** the gate for the second organization (O15) must wait only for the **organization** work of the enabled functions, not for every service's permission adoption. Today the chain O15 → O23 → P9 → P8 → backend permission issues makes the gate depend on all of them. P8 tanda 0 must be the verifiable milestone that O10, P9 and O23 wait for.
- **P9:** organization backoffice for packs, assignments, added and denied permissions with the Spanish catalogue, and platform permission administration, separate from tenant. Spanish and English dictionaries with the paired-keys test (`dictionaries.spec.ts`). The denial screen may come later (D-P5); its model and API may not.
- **P10f:** consumer of `PERMISSIONS_CHANGED` over the existing notification SSE stream that only re-requests capabilities, with fallback by focus, 403 and expiry. **Optional (D-P3).** The stream today carries only bell events and registers emitters by user UUID, with no pack or organization notion, so a separate server task in notifications is needed if it is built.
- The frontend is a monolith shared by all groups. The pull request is prepared by this front (on request) and is coordinated with the other groups that touch the same routes and session.

## 16. Compose and infrastructure

- **P1:** key `permissions` in schemas and renderer, validation (7.2), separate generated catalogue, delivery to Users, tests and **catalogue documentation** (not a header: R1-P.20 says there is no `X-Permissions` header to document).
- **P1b:** scope `users.authz.read` in `offers` of Users and in `needs` of every consumer, clients and grants in Users, reproducible Vault seed, configuration of each consumer. Do not seed human permissions or packs from Vault, and do not create a client for the starter artifact [V per R1-P.1].
- **P4k:** fix `users.events` for `permissions.changed`: authorized producers and protection (D-O5), retry and DLT, and delivery to every cache and instance. Do **not** create another topic by confusing the logical name with the topic (R1-P.8). Card G1 item 5 still says "provision permissions.changed"; that is not the contract's topic.
- **Runbook order:** catalogue → Users → credentials → starter → consumers → frontend. `authz=off` must not disable `ResourceOrgGuard` nor re-enable services that have not migrated for another organization.
- Compose stores only the **runbook** of organization creation, not their data.

## 17. Observability and traceability

- Every request and message carries `traceparent` and `X-Request-Id`. Each service restores them in its log and forwards them on outgoing calls and Kafka headers.
- Gateway: rejects a `traceparent` with a zero `trace_id` or `span_id` (today's pattern accepts it) and replaces it with a generated one.
- Kafka: correlation in message headers. Accounting, llm and backoffice already do it; Users' publisher and notifications' audit listener do not.
- No span export exists: the integrated compose has no Jaeger or OTLP collector. Correlation is by ids in logs.
- Decision log and shadow diff as in 12.5.
- 404 by another organization: the client sees the same generic 404; the log has `reason_code=organization_mismatch` with the **caller's** organization. The row's organization is not written in clear.

## 18. Security notes

| Threat | Mitigation |
|---|---|
| Client forges identity headers | Gateway always erases the reserved headers and injects its own; `X-Organization-Id` joins the list, and `X-Delegated-User` is only accepted on service-token calls. No port of Users is published |
| Privilege escalation through packs or denials | Section 6.3, transactional checks, tests of two concurrent admins, foreign packs, cross targets, self-assignment, removal of a denial |
| Revoked permission still served | Event invalidation, TTL 60 s, grace 5 min; 4xx from Users discards the entry; sensitive operations deny without grace; documented residual window |
| Users unavailable | Cache with grace, then deny; Users becomes a runtime dependency of every service: measure load when services start asking |
| Existence of another organization's rows | Equal generic 404, same builder as the host's missing-row handler |
| Service token reused to ask about people | Dedicated scope `users.authz.read`; person and assessment tokens do not pass; scopes and permissions kept in separate catalogues, with no equal strings (8.3) |
| Support access abused | Grant stored in Users, reason, 8 h maximum, audited; read-only by recommendation (S1); without a grant, 404 |
| Event forged on Kafka | Not authenticated today; accepted for this delivery with `organization_id` validated by each consumer (D-O5) |
| Sensitive data in logs | Fixed field allow-list; no tokens, cookies, email, name, IP or bodies |
| Lock-out of administration | System packs not emptiable; last-admin rule (D-P2, 409 under lock); explicit platform bootstrap |
| Stale decisions in delayed jobs | Validate the actor's permission when enqueuing; sensitive operations revalidate when executing and downloading (D-P7) |

## 19. Test strategy

- **Equivalence (P3b):** for each of the four roles, the endpoints that answer 2xx before and after moving to permissions are the same. Matrix by method, route, resource, actor, ownership and state, including allow, deny, own and foreign resources and service callers. Same endpoint does not mean same resources (accounting separates own, staff, membership and bypass). Differences that **fix a bug** are approved separately; bugs are not preserved just to match 2xx. P3b delivers first the inventory and expected cases for Users (it must not wait for adoptions); each service's adoption runs its own matrix and attaches results (the team's template section 9 is the base).
- **Starter:** modes `off`, `shadow`, `on`; first access without cache; timeout; TTL and exact grace boundary; event during an in-flight response; no resurrection of invalidated entries; miss deduplication; complete private logs; Spring Boot versions of the real consumers; the support-session case once S1 is decided.
- **Users:** effective calculation with deny winning; version coherence across both APIs; rollback publishes nothing and a commit is recoverable; every producer of a change (administration, block, deactivation, organization suspension, catalogue reconciliation); concurrency of the last admin (409); templates and copies independent; tenant accounts never receive `platform` permissions; Flyway from an empty database green with unique versions and synchronized audit tables.
- **Gateway and transport:** scope present, absent, wrong audience, person and assessment callers on the internal route.
- **Frontend:** login, restore, focus, organization change, 403 without replay and without logout, 404 neutral, logout clears state, Spanish and English dictionaries paired.
- **Shadow window:** define window, traffic and thresholds (latency, QPS, errors) so that "zero unexplained differences" is auditable.
- **CI:** P13 asks for required checks on `develop`. **This conflicts with a standing rule of this team: CI workflows are not moved to `develop`; verification is run locally** (N6). Until that is settled, each owner runs the checks locally and the evidence is attached to the pull request.

## 20. Rollout plan

Effort: S small, M medium, L changes a model or a contract between teams. Tasks are those of the plan; `O*` tasks belong to the organization front (appendix F).

### 20.1 Tasks

| # | Repo | Effort | Depends on | What |
|---|---|:-:|---|---|
| P0 | compose + users | M | Contract | Freeze the list of codes and owners, the `platform` space, endpoint URLs and the event contract. Fix cards with incompatible codes (four parts, wildcards, `manage`). Resolve the collisions with scopes (8.3). Freeze with owners the entity → scope matrix of llm, parameters and notification templates, solving G4's contradictions. Segment-membership validation (with `platform` apart) |
| P2m | users | M | O22 | Done in writing: `docs/organizations/MIGRATIONS.md` of `feature/org-events` gives permissions `V111` to `V149` and `V160` onward; check `origin/develop` for new versions before each migration |
| P6a | users (`authz-starter/`) | M | P0 | Create the independent project with permission and guard interfaces. **Delivered as a local branch** (section 12) |
| P1 | compose | M | P0 | Key `permissions`, schemas and renderer, validation, separate catalogue, delivery to Users, tests and docs |
| P1b | compose + users | M | P0 | Scope `users.authz.read`, clients and grants, Vault seed, consumer configuration |
| P2 | users | L | O1, P2m, P0 | Packs, assignments, exceptions, scope restrictions, audit, anti-escalation, concurrent last-admin protection (D-P2), templates and copies |
| P2c | users + compose | M | P1 | Load the human catalogue at startup and validate its revision; an invalid one keeps Users from being ready |
| P3a | users | M | P2, P2c, O1 | Seed the six factory packs and deliver the assignment and startup routine with fixtures. Does **not** run the environment seed or assign accounts (O13) |
| P3b | users | M | P0, P3a | Equivalence matrix for Users (section 19) |
| P4 | users | L | P2, P2c, O1, P4t | One calculation for the internal endpoint and capabilities, common transactional interface, versioning, outbox and audit in one commit |
| P4r | gateway + users + starter | M | P0, O6 | Route, scope and audience of the internal endpoint through the gateway (decision 7). The organization front changes the gateway |
| P4k | compose + starter | M | P0, D-O5 | `users.events` for `permissions.changed`: producers, protection, retry, DLT, delivery to every replica |
| P4t | users | M | P2m, O5 | Audit of permission mutations on top of O5's outbox and trace support |
| P5 | users | L | P2, P2c, P4 | Administration API with scope and access-increase checks (also when removing a denial) and catalogue read; declare Users' permissions |
| P6 | users (`authz-starter/`) | L | P6a, P4, P4r, P4k, O12 | `@RequirePermission`, cache, Kafka invalidation, modes, decision events, role → permission translation, tests of time, concurrency and compatibility. Close the gaps of 12.9 (startup validation, sensitive-operation mode, support session) |
| P8 | frontend | L | P4, O8, O9 | Capabilities in memory, guards, refreshes, 403 and 404 behavior. Tanda 0 for Users and platform; later tandas per service |
| P9 | frontend + users | L | P5, P8 (tanda 0), O10 | Pack backoffice, platform administration (API and model; screen may wait, D-P5), es/en |
| P10f | frontend | M | P8, notice from notifications | **Optional (D-P3).** SSE consumer re-requesting capabilities, with fallback |
| P13 | users + compose + starter + frontend | M | In parallel from P0; closes after adoptions | CI integration, evidence of versions, Flyway from empty, fixtures, shared runbook (subject to N6) |
| P12 | all | M | Migration of all services, P8, O15, P13 | Retire role decisions in HTTP, UI, internal policies and jobs; the role stays as a label and service scopes stay |

P7 (pilot shadow) and P11 (adoption by service) were retired from the plan; the R4-D review finds neither as current work. Their content lives in the per-repository plan (section 20.4). Decisions D-P1, D-P2, D-P3, D-P5 and D-P7 no longer appear as dependencies because they are closed; D-P4 and D-P6 were retired identifiers.

### 20.2 What can start now

- **No decision blocks the start.** P0 is drafted (`docs/P0-permission-catalogue.md`, about 77 person permissions, Appendix E) and approved in its main points on 16/10; the Users and platform codes are frozen. The lists of the other services, including the entity → scope matrix of llm, backoffice and notifications, are provisional and confirmed by each owner when the service's wave arrives, since nothing depends on them before.
- **Done on local branches, not pushed (16/10):** P1 (key `permissions`, validation and generated `permissions.json` in `tpi-system-compose`, branch `feature/permissions-catalogue`), the delivery mount of the catalogue to Users, the offer of `users.authz.read` (the rest of P1b, Vault seed and consumer configuration, waits for P4r) and P2c (`PermissionCatalog` loaded and verified at startup in `tpi-users`, branch `feature/permission-catalogue-loader`). The renderer (`tpi-system-compose` `f448423`) and the Users loader both enforce the mandatory `reason` of decision 25.
- **Persistence of P2 (17/10, now in `feature/permissions`):** migrations `V111__permission_packs.sql` and `V112__user_access_grants.sql` (tables `permission_packs`, `permission_pack_items`, `user_pack_assignments`, `user_permission_grants`, `account_access_versions`); a SYSTEM pack is one shared row, a CUSTOM pack belongs to one organization and may be a copy; entities, repositories, `EffectivePermissionService` (the one calculation, also filtered by the catalogue), `AccessVersionService`, `PermissionAdministration` (create, copy, edit, delete packs; assign, remove, add, deny and clear permissions, each with the escalation, scope and last-administrator rules and a version bump) and `AdministratorGuard` (organization row lock under READ COMMITTED, so two administrators removing each other at once leave one: the test repeats it 8 times). `FactoryPackSeeder` creates and corrects the six system packs at startup and `InitialPackAssignment` is the P3a routine. The integration tests with Testcontainers pass (see the totals below). Then, in the same branch: `V113__permission_audit.sql` and `PermissionChangeRecorder`, which in the transaction of every effective change writes the audit line (actor, target, operation, permission or pack key, version after, trace and request ids) and the `PERMISSIONS_CHANGED` event to the outbox on `users.events` (one event per account, or one per pack, never one per holder, and never carrying permissions); `PermissionsController` with `GET /api/users/internal/authz/users/{id}/permissions` (service token with `users.authz.read`; persons and sessions are refused) and `GET /api/users/me/capabilities`; and `EffectiveSupportGrantPermissions`, the adapter that opens the organization front's `SupportGrantPermissionChecker` (`platform.support.write` to manage, `platform.support.access` to use). Done afterwards in the same branch (17/10): the administrator rule on deactivation (`AdministratorGuard.requireRemainsWithout`, 409 `last-org-admin`, READ COMMITTED, scalar reads after the lock, tested with two administrators deactivating each other at once, repeated 5 times); the pack of its role for every organization account created by registration, invitation, staff invitation or the administration (`InitialPackAssignment.forNewAccount`); the support-session answer (`EffectivePermissionService`: a live session on a valid grant gives the granted organization and only its read permissions, empty if the organization is suspended); in the starter, startup validation of every `@RequirePermission` against the format and the generated catalogue (`authz.catalog-path`, N8) and the `sensitive` mode without stale grace (S4); and in compose `USERS_AUTHZ_BASE_URL` for every consumer of `users.authz.read`. 962 unit and 159 integration tests pass, and the starter has 134 of its own. Still to do: the TUP bootstrap must give its first administrator the `ORG_ADMIN` pack (a call of the organization front's seed, O13, to `InitialPackAssignment.give`); Users enforcing its own endpoints with permissions (it needs the starter as a dependency, which depends on how the artifact is published, and a `shadow` stage first); the support-session cache is bounded by the 60 s TTL because starting a session does not publish an event; the frontend (P8, P9), which waits for the organization routes (O8, O9); the rest of the starter (P6) once the gateway route (O6) and `ResourceOrgGuard` (O12) exist; and the Vault seed of the consumers' clients.
- **Also done on local branches (17/10):** the starter imported from the bundle as `feature/authz-starter` (base `0bafc7d`), and in `tpi-users` branch `feature/permission-packs-core` the pure rules of P2 (effective permissions, escalation guard, scope rules, last-`ORG_ADMIN` check), the six factory pack definitions and the Users half of P3b: a test that compares the endpoints each role passes through `@PreAuthorize` with the ones its pack grants. That test caught that the `ADMIN` pack holds **12** permissions, not 13: only `PROFESSOR` could ask for a whitelisting. Persistence waits for O1.
- P2m: settled by `docs/organizations/MIGRATIONS.md` (`V111` to `V149`, `V160` onward for permissions).
- O1 is available as `origin/feature/org-events`; our Users branches are based on it. P2 persistence, P3a, the support permission adapter and P5 can start.
- P6a already exists as a bundle. Importing it into a branch of `tpi-users` needs only `origin/develop` at `0bafc7d` or later, which the current `develop` satisfies. The reply of 16/10 allowed the import and it was done.
- P2 can be **designed** in parallel, not integrated before O1.
- P8 tanda 0 can be designed against the capabilities contract.

### 20.3 Order and gates

Phases: 0 freeze contract; 1 Users and compose with flags off; 2 shadow; 3 first consumer in shadow; 4 organization state and header active; 5 each service's migration with `ResourceOrgGuard` and `@RequirePermission`; 6 general opening; 7 retire role decisions [from the joint agreement]. A service that has not migrated must not enable its functions for any organization other than the first (D-O2). After the second organization opens there is no rollback to a binary that ignores the organization.

Retirement (P12) is declared done only with a **signed inventory of every service checklist**: nobody reads `X-User-Roles` to authorize, internal policies and jobs included (for example accounting authorizes a ledger reversal by `ActorRole.ADMIN` outside HTTP, and Users keeps internal `Role.GESTOR` checks) [V per R1-P.14].

Our deliverables are the **gate of every wave**: the per-repository plan says no other repository is touched before the catalogue, the endpoint and the starter exist (wave 0). The critical path is P2 (needs O1) → P4 → P6.

### 20.4 How the other services migrate (per-repository plan)

**Who does what.** The plan proposes that **the Identity team implements** the change in each repository with **one worker per repository**, built from the service's file (ficha); the **owning team reviews and approves the pull request**. A team that prefers to do it itself follows the same recipe with the template and the skill. At most two workers at a time, with the heavy Maven verification run serially. Pull requests go to `develop` **only when asked**. The Users team writes the issues later (team decision). Before wave 1 (notifications and course) those teams only need the shared starter and the gateway route to the permissions endpoint; their materials already exist in `issues/` and `paquetes/course.md`.

**Waves**

| Wave | Content | Services |
|---|---|---|
| 0 | Preparation by both fronts: contract frozen, starter on its branch, catalogue and permissions endpoint, `org_id` and header in the gateway, and delivery 1 of course (the course → organization source as a query API, without changing events) | our repositories, course (delivery 1) |
| 1 | What Users touches first and what everyone depends on | notifications, course |
| 2 | Academic core and backoffice; mandatory before the second organization | roadmap, accounting, market, backoffice |
| 3 | Challenges and assessment; engine last because of circular dependencies with practical and roadmap | sandbox, practical, theoretical, engine, desktop |
| 4 | AI; first decide what is global and what belongs to the organization | llm |

**Recipe (14 steps).** Two independent issues per service, organization (mandatory before the second organization) and permissions (needed for people's permissions to take effect and to retire roles; does not block the organization wave). Ficha completed with the team through the skill `onboarding-permisos-org` (up to four questions per round, code citations, no invention). Green baseline with fixtures first. Branches `feature/organizacion-<service>` and `feature/permisos-<service>` from `develop`, one pull request per issue (they may be joined if the team prefers). Add the starter in `off` mode. For permissions: declare the permissions with **one pull request in compose per team, rebased before merging**, plus `needs: users.authz.read`; run `shadow`; review and approve differences (a current bug is not turned into a permission); switch to `@RequirePermission` and `on` in TUP; sign the permissions checklist. When the organization issue closes, the service is added to the versioned manifest of enabled functions (the second-organization gate). Events: the reader that accepts both versions is deployed before the producer that publishes the new one.

**The ficha.** Eleven sections (0 to 10) in `plantilla-equipo.md`: service data, how it authorizes today, permissions it declares (one row per entity, a ready-to-paste `permissions:` block, three fixed questions), resource rules that stay, organization data, tasks, migration plan with independent states per issue, risks, equivalence table, evidence.

**State of the issues.** Only two issues are drafted, for **accounting** and **notifications**. Both say they are not needed now, do not block the organization migration of the service, and open once the starter and the catalogue exist. The rest are written later by the Users team. The accounting issue also asks to adapt the identity filter, the actor providers and the Kafka reversal to propagate the actor, the organization and the resource ids and to resolve permissions by asking Users with the local cache, **without carrying permissions in tokens, headers or events**.

**Caveats of the plan.** Market has only `/ping` in `main` and desktop only a README: their tasks come from a card describing another branch and cannot be verified. The eleven external clones expose only a shallow `main`. The R4-D review still lists contradictions in the pages (single pull request against two issues, accounting as pilot in the agreement and wave 2 in the plan, roadmap order), which are corrections for the document owner.

### 20.5 Pull requests and merge order [D, 17/10]

The fewest pull requests possible, none opened until everything is integrated. Two are ours, both to `develop`:

| # | Repo | Branch | What it carries |
|---|---|---|---|
| 0 | `tpi-users` | `feature/org-events` | The organization front's own pull request (O1, O5, support grants). Ours are based on it, so it merges first; that front relocates it onto the current `develop` |
| 1 | `tpi-system-compose` | `feature/permissions-catalogue` | Registry key and validation, the generated catalogue and its mount, `users.authz.read`, the mandatory `reason`, and the 24 permissions of Users. Independent of Users' code |
| 2 | `tpi-users` | `feature/permissions` | Everything of Users in one branch: the catalogue loader, the pure rules, persistence (V111 to V113), the administration, the internal endpoint, capabilities, audit and events, the administration API, the support adapter, the docs and the starter (`authz-starter/`: its two commits cherry-picked unchanged plus one of ours with the startup validation and the sensitive mode) |

`feature/permissions` is built from `feature/permission-packs-core` plus the two starter commits. The earlier branches (`feature/permission-catalogue-loader`, `feature/permission-packs-core`, `feature/authz-starter`) stay as they are and are not used for the pull request. Publishing the starter by merging it is covered by the user's decision of 17/10; the organization front also writes in `authz-starter/` (O12), so who merges first must be agreed with it.

Later ones (the frontend, the changes in `UserService`, the rest of the starter and one compose pull request per team for their permissions) go after these, in the order of the task table.

## 21. Decision register

### 21.1 Closed on 2026-10-16

| # | Decision | Resolution |
|---|---|---|
| D-P1 | URL of the internal endpoint | Option A, through the gateway, service token (decision 7) |
| D-P2 | "Last ORG_ADMIN" | Decision 8 |
| D-P3 | SSE notice | Optional (decision 9) |
| D-P5 | Platform permissions screen | API and model plus runbook procedure; screens may wait (decision 10) |
| D-P7 | Sensitive operations | Revalidate at enqueue, execution and download; no grace with Users down (decision 11) |
| D-O1 to D-O6 | Organization front | Section 13.2 |
| Contract section 14 | The 11 open questions | All resolved (decisions 9 to 14 and 20) |
| D-P4, D-P6 | Named as pending by R2-P | Retired identifiers; not found as current work by R4-D |

### 21.2 Open

| # | Point | State | Who decides |
|---|---|---|---|
| **S2** | Line 270 of `multitenancy/joint-agreement.md` in the complement still says: `Starter \| Lo mantiene el grupo de identidad, módulo propio en repositorio propio \| Ok`. Its section 10 and the package author's answer say directory in `tpi-users`. Not edited yet | The user will correct it themselves | The user |
| **S6** | The permissions that let Users activate support grants: the organization branch asks for an adapter of `SupportGrantPermissionChecker` (`requireManage`, `requireUse`). Proposal: `platform.support.write` to manage grants and `platform.support.access` to use one | To declare in the Users catalogue and implement with the effective permissions | This front |

### 21.3 Closed since the previous draft

Closed in the reply of 16/10 and the verification of 17/10:

| # | Point | Resolution |
|---|---|---|
| N1 | Person permissions equal to service scopes | Renamed (decision 24); the renderer rejects equal strings; near matches stay with a convention |
| N2 | `manage` actions and singular entities in card G1 | Replaced by six `read`/`write` administration permissions (decision 23); a third action needs `reason` (decision 25) |
| N3 | `capabilities` | Own endpoint (decision 13) |
| N4 | `ETag` | None; `version` is enough (decision 12) |
| N5 | Where the starter lives and how it is shared | Directory in `tpi-users`, bundle or branch push when ordered (decision 14); importing the bundle was allowed and done |
| S1 | What a platform account may do in a support session | Read-only, enforced by Users with its grant; the starter does not read the `support` mark (13.2). Confirmed by the organization front |
| S5 | Who builds O1 | Nobody has to: it is delivered as `feature/org-events` (13.1) |
| N6 | CI on `develop` | P13 adjusted; local verification (decision 26) |
| N7 | Topic of the audit event | `identity.audit.events`, where `ROLE_CHANGED` goes today |
| N8 | Validate annotations against the catalogue at startup | Yes (decision 27) |
| N9 | TTL, grace and shadow window | 60 s and 5 min, measured under load (decision 27) |
| N10 | Kafka group id per replica | `<app>-authz-<instance>` (decision 27) |
| N11 | `proxyTargetClass = true` | Explicit in each integration (decision 27) |
| N12 | Mapping of today's `ADMIN` accounts to packs | Explicit assignment, never automatic (decision 27) |
| S3 | Gate of the second organization | O15 waits only for organization work; P8 tanda 0 is the milestone O10, P9 and O23 wait for |
| S4 | Sensitive-operation mode in the starter | Added to P6 (decision 27) |

## 22. Risks

| Risk | Mitigation |
|---|---|
| Users becomes a runtime dependency of every service | Cache with grace; measure load when services start asking; define behavior when Users is down |
| Turning a current bug into a permission (for example listing other people's attempts) | Differences that fix errors are approved separately (section 19) |
| Two people on the same Flyway baseline collide (already happened with `V102`) | One range per front, written in `docs/organizations/MIGRATIONS.md`; fetch and check `origin/develop` before each migration |
| Retirement declared done while role checks remain | P12 depends on every service checklist and on the isolation gate |
| Kafka does not authenticate producers | Accepted for this delivery (D-O5); `organization_id` validated by each consumer |
| Uncoordinated migration across 12 teams | Waves, dual period (`roles` and permissions), shadow mode, a retirement date agreed in advance |
| Stale permission window of about 6 minutes with Users down and a missed event | Document; shorten TTL or grace if the risk is not accepted; sensitive operations deny without grace |
| 404 for another organization distinguishable from a missing row | Same problem builder; MVC regression per service |
| Frontend drifts from backend | The frontend reads codes from `/me/capabilities`, not role names |
| Starter incompatible with a service's Boot version | Compatibility matrix per service |
| Support session denied or over-privileged | Decide S1; test both the allow and the deny case |
| Equal strings in the person and service catalogues | Cross-catalogue check in the renderer (8.3) |
| Gate of the second organization waits for every permission adoption | Milestone S3 |
| Documents of the package still contradict each other (pages, order of waves) | Ask the owner to correct them; this spec follows the contract and the plans |

## 23. What is not verified

- Runtime of everything: Flyway execution, latency and QPS, Maven publication, real grants and clients in Users and Vault, broker ACLs, real fan-out between replicas.
- Whether the starter's tests pass (they could not run offline here).
- Other teams' code (course, accounting, llm and so on) beyond what the cards and reviews quote. The eleven external clones were read only on a shallow `main`; market, desktop and parts of practical describe another branch.
- Whether a deployed server uses Jaeger or another collector that does not appear in the repository.
- The documents still not received (section 0).
- Dates: the package documents refer to 2026-10-17 as past (and the starter decision to that day) while the local date is 2026-10-16.
- **A correction of an earlier estimate:** the first draft assumed 180 to 360 permissions (12 services × 15 to 30). The candidate lists in the plan total about **77** (Appendix E). The decision not to put permissions in the token stands for the other reasons in decisions 1 to 3 (packs, denials, freshness in seconds), not because of size.

## Appendix A. Inventory of role-based authorization in `tpi-users`

Read on local `develop` (`c4fc3d5e`) [V].

### A.1 Controllers

| Controller | Line | Expression | Target |
|---|---|---|---|
| `UserController` | 149 | `principal.isPerson() or hasAuthority('users.profile.read')` (+ STUDENT rejection inside the service) | Keep; CA2 stays as a rule |
| `UserController` | 174 | `hasRole('MS') and hasAuthority('users.git-author.read')` | Service scope, unchanged |
| `UserController` | 192 | `hasAnyRole('ADMIN','GESTOR','PROFESSOR')` | `users.users.read` |
| `UserController` | 216 | `hasRole('ADMIN')` | `users.users.create` |
| `UserController` | 261 | `hasAnyRole('ADMIN','GESTOR')` | `users.users.write` |
| `UserController` | 290 | `hasAnyRole('ADMIN','GESTOR')` | `users.roles.write` |
| `WhitelistController` | 81, 103, 123, 168, 192 | `ADMIN_OR_MANAGER` | `users.whitelist.write` / `read`, `users.whitelist-requests.read` / `resolve` |
| `WhitelistController` | 148 | `hasRole('PROFESSOR')` | `users.whitelist-requests.write` |
| `StaffInvitationAdminController` | 47, 61 | `hasAnyRole('ADMIN','GESTOR')` | `users.staff-invitations.write` |
| `InvitationAdminController` | 60 | `hasRole('ADMIN')` | `users.invitations.write` |
| `AccessHistoryController` | 66 | `principal.isPerson()` | Own data, unchanged |
| `AccessHistoryController` | 93 | `hasRole('ADMIN')` | `users.access-history.read` |
| `AuditController` | 86 | `hasRole('ADMIN')` | `users.audit.read` |
| `NotificationPreferenceController` | 43, 59 | `principal.isPerson()` | Own data, unchanged |
| `NotificationPreferenceController` | 77 | `hasRole('MS') and hasAuthority(...)` | Service scope, unchanged |
| `MiniProfileController` | 54 | `principal.isPerson() or hasAuthority('users.profile.read')` | Any person or service scope, unchanged |
| `AssetController`, `UserBatchController`, `UserDirectoryController` | various | `hasAuthority('users.…')` | Service scopes, unchanged |

### A.2 Rules inside services (resource-level, role label)

| Service | Line | Rule | Treatment |
|---|---|---|---|
| `UserService.profile` | 166 | STUDENT caller rejected (CA2) | Keep behavior |
| `UserService.profile` | 170 | `isAdmin` unlocks email and status fields | Revisit with the permission model |
| `UserService` (listing) | 202 | GESTOR and PROFESSOR see only PROFESSOR and GESTOR rows | Resource rule, stays |
| `UserService` (deactivate) | 281–290 | A GESTOR only acts on PROFESSOR and GESTOR; not on self; an ADMIN cannot deactivate self | Resource rule, stays |
| `UserService` (deactivate) | 324 | Last active ADMIN protected (`repo.lockActive`) | Replaced by the D-P2 rule |
| `UserService.changeRole` | 372–383 | Same GESTOR scope, no self change, last-ADMIN protection | Resource rule, stays; last-admin per D-P2 |
| `WhitelistService` | 56 | `WHITELISTABLE_ROLES` = ADMIN, GESTOR, PROFESSOR | Role as data |
| `WhitelistService` | 317–319 | ADMIN sees all entries, others see GESTOR and PROFESSOR | Resource rule, stays |
| `WhitelistService` | 578, 592 | Actor must be ADMIN or GESTOR to resolve; PROFESSOR to request | Replaced by permissions |
| `RegistrationService`, `InvitationRedemptionServiceImpl`, `GitLinkEmailPolicy` | various | STUDENT-specific flows, staff-role checks | Role as a label for the flow; stays |

## Appendix B. Package inventory

| Delivery | File | Contents |
|---|---|---|
| Permissions package | `LEEME.md`, `LEEME-paquete-permisos.md` | Entry points, order of reading, first tasks, closed decisions, owners and baseline, work rules |
| | `contrato-v0.md` | The contract: token and headers, organizations, catalogue, endpoint, event, starter, events and async work, security, no data migration, compatibility, traceability, frontend, caller types, questions (all resolved) |
| | `plan-frente-permisos.md` | 20 tasks in phases H0 to H5, closed decisions, risks, crossings with the other front |
| | `reviews/R1-P.md`, `reviews/R2-P.md` | Two critical reviews of the plan: 20 findings and a follow-up with 11 more |
| | `cards/G1.md` | Cards for users, gateway, compose, frontend and frontend edge, with code citations |
| | `01-roles-y-permisos.html`, `05-flujos.html`, `imagenes/*.png` | Explanatory pages and diagrams (roles and packs, request life, frontend) |
| | `starter/authz-starter/`, `starter/authz-starter.bundle` | Starter sources and the two commits |
| Complement | `multitenancy/joint-agreement.md` | Decisions C1 to C16, the contrast of the two models, D1 to D18 and Ramiro's answers; sections 4.2 and 10 prevail |
| | `plan-frente-organizacion.md` | 23 organization tasks (Appendix F) and decisions D-O1 to D-O6 |
| | `plan-de-migracion-por-repo.md`, `07-migracion-por-repo.html` | Waves 0 to 4, the 14-step recipe, per-repository notes, tasks and risks |
| | `paquete-equipos.md`, `paquete-organizacion.md`, `course.md` | What is asked of a service team, the organization front's entry point, what is asked of course |
| | `plantilla-equipo.md`, `skill-onboarding-permisos-org/` | The ficha template and the skill that fills it (copies of the contract and the template identical to the main ones) |
| | `issues/accounting-permisos.md`, `issues/notifications-permisos.md` | The only two permission issues drafted |
| | `cards/G2.md`, `G3.md`, `G4.md` | Cards for course, roadmap, accounting, market, backoffice; challenges and desktop; notifications, sandbox, llm |
| | `reviews/R1-O.md`, `R2-O.md`, `R3-D.md`, `R4-D.md` | Reviews of the organization plan and two rounds of document review |
| | `reports/T1.md` to `T3.md`, `informes-base/A.md`, `B.md`, `n2.md` to `n5.md` | Traceability, service-to-service calls and frontend reports; base audits (earlier models, superseded where the agreement says so) |

Work rules from the package (apply to everything above): branches `feature/…` from `develop`; pull requests go to `develop` **only when asked**; code, comments and commit messages in English, user-facing text in Spanish; API JSON in snake_case; no agent session identifiers in commits, pull requests or issues; every statement about code cites `repo/file:line` and anything unverified is marked as such; if the contract clashes with the code, record an open question instead of improvising.

## Appendix C. Acceptance checklist for this front

- [ ] The list of codes, owners, `platform` space, endpoint URLs and event contract are frozen (P0), with no code equal to a service scope.
- [ ] The renderer accepts and validates `permissions`; the catalogue is generated apart from scopes and reaches Users; an invalid catalogue keeps Users from becoming ready.
- [ ] `users.authz.read` is offered by Users and needed by each consumer; a pilot client gets a token with the right audience and the route rejects persons, sessions and cookies.
- [ ] Packs, assignments and exceptions exist; deny wins; editing a template or a copy does not change another copy; no foreign pack can be assigned; tenant accounts never hold `platform` permissions.
- [ ] No mutation can escalate permissions (including removing a denial); the last `ORG_ADMIN` cannot be removed, blocked or left without permissions under concurrency (409).
- [ ] The internal endpoint and capabilities give the same data for the same account and version; a rollback publishes nothing and a commit is recoverable.
- [ ] Every producer of an effective change increments the version and writes outbox and audit in the same commit.
- [ ] `PERMISSIONS_CHANGED` reaches every replica; a duplicate or a rebalance does not lose an invalidation (tested with two replicas).
- [ ] The starter passes all modes, failures and races, on the Boot versions of the real consumers, validates annotations at startup, and includes both modules.
- [ ] The support-session case (S1) is decided and covered by a test.
- [ ] For each of the four roles, Users' endpoints answer 2xx exactly as before (differences that fix bugs approved separately).
- [ ] The frontend holds capabilities only in memory, waits in guards, refreshes without duplicating, and a 403 refreshes once without replay or logout.
- [ ] Nobody reads `X-User-Roles` to authorize; the role is a label; service scopes are kept.

## Appendix D. What changed from the earlier drafts

| Earlier draft | Now | Why |
|---|---|---|
| Permissions in the JWT and in `X-User-Permissions` | Not in token, cookie or headers; each service asks Users and caches | Decision 1. It also removes the cookie and header size limit that the first draft tried to manage |
| Wildcards (`svc.*`, `*`) and short codes | None | No size problem without the token; clearer for people building packs |
| Size budget and CI size test | Not needed | Same reason |
| Role resolved to permissions at login | Role is a label; permissions come from packs, additions and denials | Contract sections 0 and 4 |
| One role per user, no per-person overrides | Per-person additions and denials are in scope, deny wins | Contract section 4 |
| Editing a role takes up to 10 minutes (token lifetime) | A change is visible in seconds by event, with TTL and grace as a bound | Contract section 5 |
| Catalogue file in compose, key `permissions` | Same, now with `label`, `description` and `scope` | Matches the earlier recommendation (D5) |
| Service scopes and people's permissions in separate catalogues | Same, plus a rule that no string is shared | Matches the earlier alternative G; the complement showed three collisions |
| No organizations | Organizations are a parallel front this one depends on | Joint agreement |
| Each service validates by hand | One shared starter library with cache, modes and decision log | Plan P6 |
| D-P1 to D-P7 open | Closed on 16/10 | Updated package |
| Starter location open | Directory in `tpi-users`, local branch | Contract section 14, confirmed |
| Per-service migration unspecified | Waves, two issues per service, a worker per repository reviewed by the owning team | Per-repository plan |
| Catalogue of 13 Users permissions | Kept as the starting list for P0, with three entries missing from the package's image | Section 8 |
| 180 to 360 permissions estimated | About 70 candidates found | Appendix E |

## Appendix E. Candidate person permissions across services

From the per-repository plan and the issues; **P0 proposal; the renames and the Users additions were approved on 16/10**. Counts are of person permissions (not service scopes). A star marks a conditional or candidate set.

| Service | Proposed permissions | Count | Flags |
|---|---|:-:|---|
| users | the 13 of section 8.1 plus `users.organization`, `users.pack` and `users.access`, each `read` and `write` | 19 | the three omitted by the package image and the six administration permissions are approved |
| accounting | `accounting.balance.read`/`write`, `accounting.inventory.read`/`write`, `accounting.hold.write`, `accounting.reversal.write` | 6 | renamed from `accounting.account.*` (it equalled an existing scope) |
| notifications | `notifications.inbox.read`/`write`, `notifications.template.write`, `notifications.trigger.write` | 4 | |
| course | `course.cohort`, `course.roster`, `course.content`, `course.activity`, each `read` and `write` | 8 | `course.activity.read` is one letter from the scope `course.activities.read`; stays by convention |
| roadmap | `roadmap.graph`, `roadmap.node`, `roadmap.advancement`, each `read` and `write` | 6 | renamed from `roadmap.progress.*` (it equalled an existing scope) |
| market * | `market.listing`, `market.offer`, `market.order`, each `read` and `write` | 6 | conditional: only `/ping` exists in `main`; renamed from `market.catalog.*` (it equalled an existing scope) |
| backoffice | `backoffice.report.read`, `backoffice.export.read`/`write`, `backoffice.parameter.read`/`write`, `platform.support.access` | 6 | `backoffice.parameter.read` is one letter from the scope `backoffice.parameters.read`; stays by convention |
| sandbox * | `sandbox.executions.read`/`write` | 2 | candidates only if human routes appear; no human actions today |
| practical | `practical-challenge.challenge.read`/`write`, `practical-challenge.attempt.read`/`write`, `practical-challenge.evidence.read` | 5 | file paths unverified in the integrated branch |
| theoretical | `theoretical-challenge.item`, `.content`, `.attempt`, each `read` and `write` | 6 | |
| engine | `engine-challenge.challenge.read`/`write`, `engine-challenge.attempt.read`/`write` | 4 | "for example" in the card |
| llm | `llm.document.read`/`write`, `llm.conversation.read`, `llm.calibration.write` | 4 | scope of the institutional profile (global or per organization) still to be frozen with the owners |
| desktop | none | 0 | consumes the server |
| platform | `platform.organization.write` (and `platform.support.access` above) | 1 | |
| **Total** | | **about 77** | |

The 40 existing service scopes are a separate catalogue and are not included.

## Appendix F. Organization-front tasks this front depends on

Defined in `plan-frente-organizacion.md` (23 tasks). Listed only to show where the permissions tasks wait.

| Task | Repo | What | Waited on by |
|---|---|---|---|
| O22 | users + starter | Manifest of migrations and file ownership; one owner of the Users baseline; order O22 → P2m → O1 → P2 | P2m |
| O1 | users | Organization model, `organization_id`, per-organization uniqueness, platform accounts without organization | P2 |
| O2 | users | Entry by slug in login, reset, activation, registration and invitation; OAuth `state` | |
| O3 | users + gateway + frontend | Token with `org_id`, one session per browser, drop the old session format | |
| O4a, O4b | users, gateway | Idempotent creation of organizations and first `ORG_ADMIN`; suspension and reactivation with live state | P4 (O4b) |
| O5 | users | Events per flow, readers first; trace persisted in the outbox; single owner of the outbox | P4t |
| O6 | gateway | `org_id`, reserved `X-Organization-Id`, rejection of zero trace ids, route of the permissions endpoint | P4r |
| O7 | FE-edge | Confirm the repository and branch that govern FE-edge | |
| O8, O9 | frontend | Routes under `/o/:slug`, state per organization | P8 |
| O10 | frontend | Platform screens by permission | P9 (needs P8 tanda 0) |
| O12 | starter | `ResourceOrgGuard` module, support access, 404 equal to a missing row | P6 |
| O13 | users + compose | Idempotent seed that creates TUP and the initial platform accounts, using P3a's routine | |
| O15 | all | Second organization and the cross matrix; gate | P12 |
| O16 | users | Isolate Users' own APIs; façade for course's current client limited to TUP | |
| O17 | users + frontend | Public bootstrap by slug; `organization_id` and slug in `/me` | |
| O18 | gateway or compose | Compatibility control per service for the second organization (D-O2) | |
| O19 | all and CI | Validation and rollback: fixtures, inventory, rehearsal | P13 |
| O20 | users + gateway + starter | Caller protocol; persistent support grants | P6, O12 |
| O21 | compose + users | Integration and configuration; does not reimplement P1b, P2c or P4k | |
| O23 | frontend | Spanish and English texts; rename Subject and Course on screen | |
| O24 | users + compose + frontend | Permanent deletion of an organization (D12 approved) | |

# P0 — Permission catalogue proposal (to freeze)

Task P0 of `SPEC-roles-to-permissions.md` (section 20). This is the list of person permissions to freeze **before** P1 (compose renderer) and P2 (Users model). The main points were approved in the reply of 16/10 (sections 2 and 4). Frozen now: the Users and platform codes (section 2), the rules, the renames and the `platform.*` space. The lists of the other services (sections 3 and 5) are provisional: nothing depends on them until that service's wave, so each owner confirms them in the service's ficha and adds them with one pull request to the registry. Nothing here is implemented in the services.

Base: `tpi-users` `develop` at `329915e4`, `tpi-system-compose` `develop` at `88fd055`, cards G1 to G4 and the two issues of the complement.

## 1. Rules applied

- Form `service.entity.action`, three lowercase parts. `read` and `write`; a third action only where roles differ today.
- `service` is the segment registered in `registry/services.yml`. The `platform` space belongs to Users.
- A third action (anything but `read` or `write`) carries a mandatory `reason` in the registry, validated by the renderer.
- **No code equals a service scope** in any `offers` of the registry (41 scopes today). Exact matches are renamed here; near matches are listed in section 4.
- `scope`: `organization` unless stated.
- Labels and descriptions in Spanish are written by each owner when the block goes into `services.yml` (P1/P2c). Only codes and scopes are frozen here.

## 2. Users (owner: identity group)

| Code | Scope | Held today by | Status |
|---|---|---|---|
| `users.users.read` | organization | ADMIN, GESTOR, PROFESSOR | derived [V] |
| `users.users.write` | organization | ADMIN, GESTOR | derived [V] |
| `users.users.create` | organization | ADMIN | derived [V] |
| `users.roles.write` | organization | ADMIN, GESTOR | derived [V] |
| `users.whitelist.read` | organization | ADMIN, GESTOR | derived [V] |
| `users.whitelist.write` | organization | ADMIN, GESTOR | derived [V] |
| `users.whitelist-requests.write` | organization | PROFESSOR | derived [V] |
| `users.whitelist-requests.read` | organization | ADMIN, GESTOR | derived [V], missing in the package image; approved |
| `users.whitelist-requests.resolve` | organization | ADMIN, GESTOR | derived [V] (third action: roles differ) |
| `users.staff-invitations.write` | organization | ADMIN, GESTOR | derived [V], missing in the package image; approved |
| `users.invitations.write` | organization | ADMIN | derived [V], missing in the package image; approved |
| `users.access-history.read` | organization | ADMIN | derived [V] |
| `users.audit.read` | organization | ADMIN | derived [V] |
| `users.organization.read` | organization | none (new) | approved; replaces `users.organization.manage` of G1 |
| `users.organization.write` | organization | none (new) | approved; settings of the own organization |
| `users.pack.read` | organization | none (new) | approved; replaces `users.pack.manage` of G1 |
| `users.pack.write` | organization | none (new) | approved; build and edit organization packs |
| `users.access.read` | organization | none (new) | approved; see packs, extras and denials of a person |
| `users.access.write` | organization | none (new) | approved; assign packs, add extras, add or remove denials (anti-escalation applies) |
| `platform.access.read` | platform | none (new) | added 17/10; see the packs and denials of a platform account |
| `platform.access.write` | platform | none (new) | added 17/10; assign packs and add or remove permissions of a platform account (D-P5: the super-admin API) |
| `platform.account.read` | platform | none (new) | M13; list platform accounts |
| `platform.account.write` | platform | none (new) | M13; create, suspend, and reactivate platform accounts |
| `platform.support.write` | platform | none (new) | added 17/10; create and revoke support grants (`SupportGrantPermissionChecker.requireManage`) |
| `platform.organization.read` | platform | none (new) | added for O4a/O4b; list organizations and read their details |
| `platform.organization.write` | platform | none (new) | package; create organizations. Suspend/reactivate is a separate operation (task O4b) |
| `platform.organization.suspend` | platform | none (new) | approved for O4b; suspend and reactivate organizations, separate from create/edit |
| `platform.support.access` | platform | none (new) | package; request temporary support access (semantics open: S1) |

Counts: 13 derived + 6 organization administration + 9 platform (`organization.read`, `organization.write`, `organization.suspend`, `support.access`, `support.write`, `access.read`, `access.write`, `account.read`, `account.write`) = 28. `ORG_ADMIN` holds the organization-administration ones; `PLATFORM_SUPER_ADMIN` holds the platform pack contents defined in Users code.

Not permissions: own data (`/me`, avatar, banner, mini profile, preferences, own access history) and the ten `users.*` service scopes.

## 3. Other services (owners confirm)

Source: cards G2 to G4 and the two issues. `*` = conditional.

| Service | Codes | Needs the owner's answer |
|---|---|---|
| accounting | `accounting.account.write`, `accounting.inventory.read`, `accounting.inventory.write`, `accounting.hold.write`, `accounting.reversal.write` + the renamed account read (section 4) | Reversal is a sensitive operation (D-P7) |
| notifications | `notifications.template.write`, `notifications.trigger.write` (inbox read/write dropped, see section 5) | Section 5 |
| course | `course.cohort.read/write`, `course.roster.read/write`, `course.content.read/write`, `course.activity.read/write` | Near-duplicate `course.activity.read` / scope `course.activities.read` |
| roadmap | `roadmap.graph.read/write`, `roadmap.node.read/write` + progress renamed (section 4) | |
| market * | `market.offer.read/write`, `market.order.read/write` + catalogue renamed (section 4) | Only `/ping` in `main` |
| backoffice | `backoffice.report.read`, `backoffice.export.read/write`, `backoffice.parameter.read/write` (+ `backoffice.default.read/write`, see section 5) | Near-duplicate with scope `backoffice.parameters.read` stays. `platform.support.access` is **not** declared here: the renderer reserves `platform.*` to users-service, so Users declares it |
| sandbox * | `sandbox.executions.read/write` | Only if human routes appear; `sandbox.executions.use` is a scope |
| practical | `practical-challenge.challenge.read/write`, `practical-challenge.attempt.read/write`, `practical-challenge.evidence.read` | Paths not verified |
| theoretical | `theoretical-challenge.item.read/write`, `theoretical-challenge.content.read/write`, `theoretical-challenge.attempt.read/write` | `content.copy` and `correction.request` are scopes |
| engine | `engine-challenge.challenge.read/write`, `engine-challenge.attempt.read/write` | "For example" in the card |
| llm | `llm.document.read/write`, `llm.conversation.read`, `llm.calibration.write` | Scope of the institutional profile (global or per organization); `llm.institutional-calibration.manage` is a scope |

## 4. Collisions with service scopes (approved 16/10)

Exact matches, now rejected by the renderer. The renames are approved:

| Proposed in plan | Existing scope of | Suggested person permission |
|---|---|---|
| `accounting.account.read` | accounting | `accounting.balance.read` (and `accounting.balance.write` instead of `accounting.account.write`) |
| `market.catalog.read` | market | `market.listing.read` and `market.listing.write` instead of `market.catalog.*` |
| `roadmap.progress.read` | roadmap | `roadmap.advancement.read` and `roadmap.advancement.write` instead of `roadmap.progress.*` |

Near matches (one letter apart; not rejected by an exact-match rule, so they need a decision):

| Permission | Scope | Options |
|---|---|---|
| `backoffice.parameter.read` | `backoffice.parameters.read` | keep both; or rename the permission to `backoffice.setting.read/write` |
| `course.activity.read` | `course.activities.read` | keep both; or rename the permission to `course.task.read/write` |

Decision: the near matches stay. Convention: the entity of a person permission is singular and a service scope may be plural. Users already breaks it (`users.users.read`), so it applies to new codes only.

## 5. Three matrices for their owners (provisional, not blocking)

Proposals derived from cards G2 and G4 and the joint agreement. They are not needed to freeze P0: each owner answers when the service's wave arrives, and until then those entries stay out of `registry/services.yml`.

### 5.1 backoffice: parameters

Today `global_parameter` is unique by key. The agreement keeps platform defaults under the super-admin and adds per-organization overrides managed by the organization's administrator.

| Code | Scope | Meaning |
|---|---|---|
| `backoffice.parameter.read` | organization | Read the effective parameters of the own organization |
| `backoffice.parameter.write` | organization | Edit the overrides of the own organization |
| `backoffice.default.read` | platform | Read the platform defaults |
| `backoffice.default.write` | platform | Edit the platform defaults |

Question for the backoffice owner: is a separate `default` entity right, or should the platform account use the same `parameter` codes with `platform` scope? (A code has one scope, so the same code cannot serve both.) Also confirm that exports revalidate the permission at enqueue, execution and download (D-P7).

### 5.2 llm: institutional profile and providers

G4 asks to turn the singleton institutional calibration profile into one per organization; the agreement and report n3 keep provider credentials, the global evaluator and calibration global under the super-admin unless an organization decision is taken.

| Code | Scope | Meaning |
|---|---|---|
| `llm.document.read` / `.write` | organization | Course RAG documents |
| `llm.conversation.read` | organization | Tutor conversations of the own organization |
| `llm.calibration.write` | organization | Institutional calibration profile of the own organization |
| `llm.provider.write` | platform | Provider credentials and the global evaluator (new, if they stay platform-wide) |

Question for the llm owner: which entities are private to an organization (profile, calibration runs) and which are platform-wide (providers, evaluator)? The proposal follows G4 for the profile and the agreement for providers.

### 5.3 notifications: inbox, templates, triggers

The user's own mailbox is own data (the owner comes from the principal), so by rule 8.2 of the spec it is not a permission: `notifications.inbox.read/write` are dropped. Templates become private to an organization, with an open question about a platform fallback.

| Code | Scope | Meaning |
|---|---|---|
| `notifications.template.write` | organization | Manage the organization's templates |
| `notifications.trigger.write` | platform | Manage the trigger catalogue, which stays platform configuration |

Question for the notifications owner: keep a platform-wide fallback template (report n2) or only private ones (G4)? Is the trigger catalogue platform-only?

### 5.4 Also missing

`reason` is filled in for every third action once the owners confirm their lists. In Users these are `users.users.create` and `users.whitelist-requests.resolve`.

## 6. Next step after freezing

P1 (done on a local branch): allow the key `permissions` in `registry/services.yml` and `scripts/render_registry.py`, validate it (spec 7.2), generate the catalogue apart from `USERS_SCOPE_CATALOG`, and add the cross-catalogue check.

# Documentation index

Start here. Documents are grouped by what you are trying to do. The house rules
for contributors and agents live in [`../AGENTS.md`](../AGENTS.md); how to run
the service is in [`../README.md`](../README.md); build, Javadoc and static
analysis commands are in [`../COMMANDS.md`](../COMMANDS.md).

## I want to understand the service

| Document | Contents |
|---|---|
| [`app_doc/`](app_doc/README.md) | Overview with class, component and sequence diagrams |
| [`SPEC-users-service.md`](SPEC-users-service.md) | The decisions (`DEC-xx`) and the reasoning behind them |
| [`plans/users-service.md`](plans/users-service.md) | The original implementation plan, task by task |
| [`TASK-ASSIGNMENT.md`](TASK-ASSIGNMENT.md) | Who owns which files |
| [`AUDIT-sensitive-actions.md`](AUDIT-sensitive-actions.md) | Which sensitive actions leave a trace, where, and who can read it |

## I want to run or configure it

| Document | Contents |
|---|---|
| [`ENVIRONMENT.md`](ENVIRONMENT.md) | Every environment variable, its default and what breaks without it |
| [`../README.md`](../README.md) | TOTP key, geolocation, login-history retention, the `prod` profile |
| [`AGENT-SETUP.md`](AGENT-SETUP.md) | Getting your coding agent configured |
| [`organizations/CONFIGURATION.md`](organizations/CONFIGURATION.md) | Organization and permission configuration |
| [`organizations/SEED.md`](organizations/SEED.md) | Initial organization and administrator seed |

## I am calling the API

| Document | Contents |
|---|---|
| Swagger UI | `/api/users/public/docs` with the stack up (the raw spec is `/api/users/public/v3/api-docs`) |
| [`ERROR-CODES.md`](ERROR-CODES.md) | The stable `code` of every error; clients switch on it |
| [`FRONTEND-ERROR-GUIDE.md`](FRONTEND-ERROR-GUIDE.md) | How the frontend should handle errors by `code` |
| [`client-credentials-on-behalf-of.md`](client-credentials-on-behalf-of.md) | Service tokens acting for an account (`on_behalf_of`) |
| [`SPEC-users-pagination-filtering-sorting.md`](SPEC-users-pagination-filtering-sorting.md) | Pagination, filtering and sorting of user lists |
| [`organizations/PLATFORM-API.md`](organizations/PLATFORM-API.md) | The platform organization API |
| [`ephemeral-notes.md`](ephemeral-notes.md) | Person-only notes endpoints |

## Kafka and other services

| Document | Contents |
|---|---|
| [`KAFKA-EVENT-CONTRACTS.md`](KAFKA-EVENT-CONTRACTS.md) | Topics and payloads: the contract with the other teams |
| [`async-enrollment/01-users.md`](async-enrollment/01-users.md) | Async student enrolment: what Users does |
| [`organizations/EVENTS.md`](organizations/EVENTS.md) | Organization scope on Users events |
| [`SPEC-invitation-delivery-result.md`](SPEC-invitation-delivery-result.md) | Invitation mail delivery results |

## Feature specifications

| Document | Contents |
|---|---|
| [`SPEC-totp-second-factor.md`](SPEC-totp-second-factor.md) | Authenticator-app second factor |
| [`SPEC-admin-emergency-recovery.md`](SPEC-admin-emergency-recovery.md), [`DECISIONS-HU-9245.md`](DECISIONS-HU-9245.md) | Administrator emergency second factor |
| [`SPEC-concurrent-session-management.md`](SPEC-concurrent-session-management.md) | Concurrent sessions |
| [`SPEC-trusted-devices.md`](SPEC-trusted-devices.md) | Trusted devices |
| [`SPEC-attendance-device-signals.md`](SPEC-attendance-device-signals.md) | Device cookie and history for attendance alerts |
| [`SPEC-secondary-email-and-google.md`](SPEC-secondary-email-and-google.md) | Secondary e-mail and sign-in with Google (flows: [`flujos-entrar-con-google.md`](flujos-entrar-con-google.md), [`flujos-correo-secundario.md`](flujos-correo-secundario.md)) |
| [`SPEC-terms-of-service.md`](SPEC-terms-of-service.md) | Versionable Terms and Conditions |
| [`SPEC-user-mini-profile.md`](SPEC-user-mini-profile.md) | User mini profile with banner |
| [`SPEC-roles-to-permissions.md`](SPEC-roles-to-permissions.md) | From roles to permissions |
| [`P0-permission-catalogue.md`](P0-permission-catalogue.md), [`BASE-PACK-SERVICE-ASSIGNMENTS.md`](BASE-PACK-SERVICE-ASSIGNMENTS.md) | Permission catalogue and the base packs |
| [`organizations/`](organizations/PLATFORM-API.md) | Organization model: isolation ([`O16-ISOLATION.md`](organizations/O16-ISOLATION.md)), support access ([`SUPPORT.md`](organizations/SUPPORT.md)), live status ([`STATUS.md`](organizations/STATUS.md)) |
| [`privacy/`](privacy/ARCHITECTURE.md) | Data-subject rights (ARCO): [architecture](privacy/ARCHITECTURE.md), [retention](privacy/RETENTION.md), [data inventory](privacy/DATA-INVENTORY.md), [audit chains](privacy/AUDIT.md), [hierarchy](privacy/HIERARCHY.md), [notifications](privacy/NOTIFICATIONS.md) |

## Something is wrong in production

| Runbook | Use it when |
|---|---|
| [`runbooks/totp-lockout.md`](runbooks/totp-lockout.md) | A user is locked out by TOTP, or the encryption key is lost |
| [`runbooks/outbox-parked-events.md`](runbooks/outbox-parked-events.md) | Events were parked after exhausting their retries |
| [`runbooks/admin-emergency-recovery.md`](runbooks/admin-emergency-recovery.md) | The last administrator is gone |
| [`invitations-runbook.md`](invitations-runbook.md) | Invitation revocation, stuck outbox, TTL, secret retention |
| [`runbooks/permission-catalogue.md`](runbooks/permission-catalogue.md) | The service refuses to start over its permission catalogue |
| [`runbooks/organization-git-permissions.md`](runbooks/organization-git-permissions.md) | The Backoffice Git integration transition |
| [`runbooks/integrating-the-authz-starter.md`](runbooks/integrating-the-authz-starter.md) | For another service team: enforcing permissions |

## Generated, do not edit by hand

| Folder | Produced by |
|---|---|
| `java_doc/` | `mvn javadoc:javadoc`, on release branches (see `COMMANDS.md`) |
| `api_doc/` | An export of the OpenAPI spec; regenerate it from `/api/users/public/v3/api-docs` |

## Historical

`plans/` holds design plans written before or while a feature was built
(`2026-*` files, `terms-of-service.md`). They explain why, but the code and the
`SPEC-*` files win when they disagree. `AUDIT-users-pagination-backward-compatibility.md`
and `secondary-email-and-google-parts.md` are working notes for earlier
changes.

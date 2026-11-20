# Users organization isolation (O16)

Users resolves a person's organization from the active `users` row and checks
that it matches the gateway-injected `X-Organization-Id`. A service request
asserts its organization with the `organization_id` query parameter (platform
contract P9, the same one Courses applies in `OrganizationScope`): the gateway
strips `X-Organization-Id` for service tokens, so the header never reaches Users
for a service. A value that is not a UUID, or that contradicts an organization
header, leaves the request unauthenticated. A service call without the
parameter is rejected with `403 access-denied` on every route that reads inside
an organization (directory search, identity lookup, batch by ids, mini profiles
and both email lookups); there is no default organization. Request bodies
never choose an organization, and the query parameter is ignored for persons. An
ordinary resource target ID in another organization uses the same
`route-not-found` problem as an absent or inactive target.

## Private endpoint scope

| Method and path | Organization rule |
|---|---|
| `GET /api/users/me` | Read the authenticated user's persisted namespace, including a platform account only when the context is also null. |
| `PATCH /api/users/me/onboarding` | Update only the authenticated user's own row in the persisted namespace. |
| `GET /api/users/profile/{id}` | Read a target only in the person's validated organization or the service's validated organization. A service that sends `organization_id` gets the ordinary check in that organization; a service without it resolves the active account globally by ID; platform accounts stay unreadable to services. |
| `GET /api/users/profile/{id}/mini` | Apply the same target-row check before returning the small profile; a service without context receives `403 access-denied`. |
| `POST /api/users/profile/mini/by-ids` | Find only accounts of the caller's organization (the person's gateway context, or the service's `?organization_id=`); other accounts answer `found: false`. A service without context receives `403 access-denied`. |
| `GET /api/users/profile/{id}/git-author` | Same rule as `GET /api/users/profile/{id}`: a service without context resolves the account globally by ID, so Practical can start an attempt for a student of any organization. |
| `GET /api/users` | Directory queries filter by the validated organization before mapping rows. |
| `GET /api/users/search` | Search only active users in the service organization; a service without context receives `403 access-denied`. |
| `GET /api/users/lookup/{userId}` | Resolve one ID only in the service organization; a service without context receives `403 access-denied`. |
| `POST /api/users/by-ids` | Resolve each ID only in the service organization; cross-organization IDs return `found: false`. A service without context receives `403 access-denied`. |
| `GET /api/users/active-ids` | Each row names its `organization_id` (`items`); a service that asserts `?organization_id=` gets only that organization. Without it the list stays platform-wide (DEC-T15 fan-out). |
| `POST /api/users` | Create an administrator using the acting administrator's persisted organization. |
| `DELETE /api/users/{id}` | Check the actor and target rows belong to the same organization before reauthentication or mutation. |
| `PATCH /api/users/{id}/role` | Check the actor and target rows belong to the same organization before changing the role. |
| `POST /api/users/whitelist` | Add an entry using the acting staff member's persisted organization. |
| `GET /api/users/whitelist` | Page only active entries in the validated tenant. Platform-only users cannot list tenant data. |
| `DELETE /api/users/whitelist/{id}` | Resolve the entry inside the acting staff member's organization; cross-organization IDs return 404. |
| `POST /api/users/whitelist/requests` | Create the request under the acting professor's persisted organization. |
| `GET /api/users/whitelist/requests` | List pending and resolved requests in the validated tenant only. |
| `PATCH /api/users/whitelist/requests/{id}` | Resolve only a request from the administrator's persisted organization. |
| `DELETE /api/users/invitations?course_cohort_id=…` | Revoke only the invitation cohort mapped to the validated organization. |
| `DELETE /api/users/staff-invitations/{id}` | Revoke only a staff invitation owned by the actor's organization. |
| `POST /api/users/staff-invitations/{id}/resend` | Resend only a staff invitation owned by the actor's organization. |
| `GET /api/users/{id}/access-history` | Read only a target user in the caller's persisted organization. |
| `GET /api/users/me/access-history` | Read only the current user's own login rows in their persisted namespace. |
| `GET /api/users/me/notification-preferences` | Read the current user's preferences in their persisted namespace. |
| `PUT /api/users/me/notification-preferences/{key}` | Update only the current user's preference; support sessions cannot write. |
| `GET /api/users/admin/audit` | Filter audit rows and page totals by the caller's persisted organization before returning data. |
| `POST /api/users/by-emails` | Same contract as the contextual route: requires the service `?organization_id=` and rejects a call without it with `403 access-denied`. |
| `POST /api/users/roster/by-ids` | Service scope `users.roster.read`. Resolve each ID (up to 500) only in the service organization and return its institutional email; cross-organization IDs return `found: false` with no email. Requires the gateway-signed `X-Organization-Id` header (missing: `403 organization-required`); `?organization_id=` is optional and must match the header when sent. |
| `POST /api/users/by-emails/contextual` | Require service organization context and classify each email only inside that organization. |
| `GET /api/users/internal/authz/users/{id}/permissions` | For a service caller with `users.authz.read`, resolve the active account globally by ID; the response carries that account's organization. |
| `GET /api/users/internal/notification-preferences/{userId}` | Read preferences only for a subject in the service's validated organization. |
| `POST /api/users/attendance/device-signals` | Validate the student row, then filter other users, class IDs, and cohort IDs to that organization. |

Self-profile preferences and provider links remain keyed by the authenticated
user ID. They do not accept a client-supplied target. Organization-scoped
permission-pack administration already derives the actor organization from its
persisted effective-permission snapshot and returns the same not-found rule for
cross-organization targets.

## Service permission lookup

The gateway admits this route only for a service token with Users as its
audience and the `users.authz.read` scope. A person token or a service token
without that scope receives `403`. This lookup is the only organization guard
exception: Users resolves the active account globally from `user_id`, without
using `X-Organization-Id`. A missing or deleted
account receives the uniform `404` response.

The response includes the target account's `organization_id`; it is `null` for
a platform account. The consuming service must compare that value with the
organization of its resource before authorizing the request. This lookup does
not change the organization checks on any other Users endpoint.

## Email lookup contract

`/by-emails` and `/by-emails/contextual` share one contract: the service must send
`?organization_id=` (P9) and a call without it is rejected with
`403 access-denied`. Both routes preserve first
occurrence order, deduplicate case-insensitively, and return one row per unique
email. If the same email exists in organizations A and B, each contextual call
returns only that organization's user ID, status, and last login. Whitelist
classification uses the same organization scope as registered-account lookup.

## Starter integration status

The merged `authz-starter/` is a standalone Maven project pinned to Spring Boot
4.0.0; Users is built against Spring Boot 4.1.1. It is not a root module or an
available dependency in this worktree, and adding a cross-version dependency
would make Users' build depend on a separately installed artifact. Users
therefore implements the same resource policy in its local
`OrganizationResourceGuard`, using `UserRepository` and gateway context. The
starter source remains unchanged. Its `SupportGrantPermissionChecker` consumer
contract is served by `GET /api/users/internal/support-grants/active` as
documented in [SUPPORT.md](SUPPORT.md).

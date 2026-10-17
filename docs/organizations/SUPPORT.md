# Temporary organization support

Users exposes support-grant routes through the private API prefix. The gateway
must authenticate a person session before forwarding these calls.

| Method and path | Purpose | Response |
|---|---|---|
| `POST /api/users/platform/support-grants` | Create a grant for a platform user and an active organization. | `201` with `id`, `platform_user_id`, `organization_id`, and `expires_at`. |
| `DELETE /api/users/platform/support-grants/{id}` | Revoke a grant and delete its current Redis session. | `204`. |
| `POST /api/users/platform/support-grants/{id}/session` | Issue the grant owner's scoped support session. | `200` with `expires_in`; replaces the browser SID, revokes its refresh family, sets `fu_at`, and clears `fu_rt`. |
| `POST /api/users/platform/support-grants/session/exit` | End the current support session. | `204`; revokes the SID and clears both cookies. The frontend returns to `/platform/login`. |
| `GET /api/users/internal/support-grants/active` | Check the delegated actor's current grant for a service. Requires `users.support-grants.read`, gateway `X-Organization-Id`, and `X-Delegated-User`. | `200` with the active grant; no-store. Missing, expired, revoked, or mismatched context returns the same 404. |

Create requests use snake_case JSON:

```json
{
  "platform_user_id": "<platform-user-uuid>",
  "organization_id": "<organization-uuid>",
  "reason": "<required support ticket or operational reason>",
  "expires_in_seconds": 1800
}
```

`expires_in_seconds` must be from 1 through 28,800 (eight hours). The recipient
and the authenticated grant manager must be active platform accounts with no
organization. The target organization must be active when the grant is created
and when its session is issued. Unknown, revoked, expired, or mismatched grants
return the same 404 response when requesting a support session.

A support session is a normal person access token scoped to the granted
`org_id`, with the additional `support: true` claim. Its JWT expiry, access
cookie `Max-Age`, and Redis session lifetime are all bounded by both the
configured access-token TTL and the remaining grant lifetime. Entering support
deletes the browser's prior SID and revokes its refresh family, including a
platform family; it also expires the platform `fu_rt` cookie. This is a
browser-wide switch because all tabs share the same cookies. Switching between
two grants deletes the prior support SID before setting the new cookie.

There is no refresh or automatic return from support. When the access token
expires, the frontend sends the user to `/platform/login`. The explicit exit
endpoint revokes the current SID, clears both cookies, and also returns to
`/platform/login`. Revocation immediately removes the recorded Redis session;
natural grant expiry is also the Redis session expiry.

The internal grant lookup derives the organization from the gateway's validated
`X-Organization-Id` and the delegated platform actor from `X-Delegated-User`;
it accepts neither value in the query or body. The endpoint has no positive
cache, returns `Cache-Control: no-store`, checks grant expiry and revocation on
each call, and records `CHECKED` or `DENIED` in the append-only audit. A missing
or invalid grant returns the same route-not-found problem.

For resource reads made under a browser support session, Users also checks the
exact validated `X-Session-Id` against the active grant. Every organization
resource lookup requires the persisted target row to match the gateway scope.
Support sessions are read-only for all private routes; only the explicit
`POST /api/users/platform/support-grants/session/exit` can write, so the actor
can end support. This boundary applies to Users even though its Spring Boot
version is 4.1.1 and the independently built starter currently pins 4.0.0.
Users therefore keeps the same policy in its local `OrganizationResourceGuard`
and internal API; consumers can implement the starter's
`SupportGrantPermissionChecker` by calling this endpoint for every decision.

`support_grants` stores the required reason, organization, grant actor, target
platform user, expiry, revocation and current support session. The append-only
`support_grant_audit` table records creation, use, revocation, checks and
denials with actor, organization, request ID and trace ID where available.
Database changes and audit rows share a transaction. Grant creation,
revocation, session start and session exit also write a user-scoped
`PERMISSIONS_CHANGED` event through the permission-change listener and
transactional outbox.

## Permission adapter dependency

Create, revoke and use checks call `SupportGrantPermissionChecker`. The
permissions front supplies `EffectiveSupportGrantPermissions`, which checks
`platform.support.write` for management and `platform.support.access` for use.
The fallback implementation denies access when that adapter is absent. The role
enum never grants support access.

Organization suspension publishes `SUSPENDED` to the live status key, emits an
organization-scoped `PERMISSIONS_CHANGED` event, and closes every account
session and refresh family after the status transaction commits. Reactivating
the organization does not restore those sessions; users must sign in again.

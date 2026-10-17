# Temporary organization support

Users exposes support-grant routes through the private API prefix. The gateway
must authenticate a person session before forwarding these calls.

| Method and path | Purpose | Response |
|---|---|---|
| `POST /api/users/platform/support-grants` | Create a grant for a platform user and an active organization. | `201` with `id`, `platform_user_id`, `organization_id`, and `expires_at`. |
| `DELETE /api/users/platform/support-grants/{id}` | Revoke a grant and delete its current Redis session. | `204`. |
| `POST /api/users/platform/support-grants/{id}/session` | Issue the grant owner's scoped support session. | `200` with `expires_in`; sets only the `fu_at` cookie. |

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
configured access-token TTL and the remaining grant lifetime. There is no
support refresh token: the endpoint leaves the platform `fu_rt` cookie alone.
Reissuing a session for the same grant deletes the earlier support session.
Revocation immediately removes the recorded Redis session; natural grant
expiry is also the Redis session expiry.

`support_grants` stores the required reason, organization, grant actor, target
platform user, expiry, revocation and current support session. The append-only
`support_grant_audit` table records creation, use and revocation with actor,
organization, request ID and trace ID where available. Database changes and
audit rows share a transaction.

## Permission adapter dependency

Create, revoke and use checks call `SupportGrantPermissionChecker`. Until the
permissions front supplies its adapter and permission catalog entry, the
default implementation denies every operation. The role enum is not used as a
replacement for the pending permissions model. The permissions owner must wire
the checker for the corresponding manage/use permissions before enabling this
flow in an environment.

Organization suspension after a support session has been issued still needs
the O4b suspension flow to invalidate that Redis session; this task checks
organization status at grant and session issuance time.

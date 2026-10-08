# Concurrent session management specification

**Component:** `users-service` (`auth` module)
**Status:** implemented
**Scope:** independent sessions, session metadata, remote revocation and the Gateway contract

This document records the session-management design implemented by the
`feature/concurrent-session-management` branch. It is the authoritative
addendum for concurrent sessions and supersedes the older single-session
assumptions in the general service specification.

## 1. Problem and objective

The first session model stored one `sid` per user. A successful login from a
second browser replaced that value, so the first browser was invalidated even
when both logins belonged to the same person. It also made it impossible to
show the person where their account was open or to close one remote session
without affecting the others.

The implemented model must:

- allow more than one active session for the same user;
- keep each session independently revocable;
- preserve the session identifier across refresh-token rotation;
- expose enough metadata to identify a device and browser;
- let a person close one other session or all other sessions;
- keep the current session safe from accidental remote closure; and
- make the Gateway reject an access token as soon as its exact session is gone.

The feature does **not** impose a maximum number of sessions and does not
implement exam-specific locking (for example, automatically closing every
device when an exam starts). Those are separate product decisions.

## 2. Session lifecycle

### 2.1 Login after 2FA

`POST /api/users/public/auth/login` only validates the credentials and creates
the 2FA challenge. It does not create an authenticated session.

`POST /api/users/public/auth/2fa/verify` is the point at which a session is
created. After the code is verified, `AuthService`:

1. creates a random `sid`;
2. creates a random refresh-token `familyId`;
3. resolves the client IP and user-agent and, when available, its approximate
   country and city;
4. stores the session metadata in Redis with the refresh-token lifetime;
5. creates the refresh-token record pointing to that `sid` and family; and
6. signs an access token containing the same `sid`.

Creating a new session never deletes or overwrites another session owned by the
same user. The access and refresh cookies are issued only after this phase.

### 2.2 Refresh

Refresh tokens are rotated on every use. The old refresh token is consumed
atomically and a new one is issued for the **same** `sid` and `familyId`.

Before rotation, the service verifies that:

- the refresh family has not been revoked; and
- the exact `{userId, sid}` session still exists.

If either check fails, the family is revoked and the response is a
`session-closed` error. A newer login from another device does not affect an
existing session, so each session can refresh independently. Successful
refreshes update `lastUsedAt` and slide the session expiry window.

Refresh-token reuse is treated as a theft signal: the complete family is
revoked and no replacement pair is issued.

### 2.3 Logout, password changes and account deactivation

| Operation | Sessions affected | Refresh families |
|---|---|---|
| Logout | Only the `sid` making the request | The supplied refresh family, when it belongs to the caller |
| Password change or password reset | All sessions of the user | All associated sessions are removed; old tokens cannot continue |
| Account deactivation | All sessions of the user | All associated sessions are removed |
| Remote close of one session | The selected non-current `sid` | The selected session's family |
| Remote close of all others | Every session except the current `sid` | Each selected session's family |

Removing a session from Redis is what makes an otherwise unexpired access token
fail at the Gateway on the next request. The Gateway may retain a session
decision for up to its configured short cache window; callers should allow that
window to elapse after logout or remote closure.

Logout requires the Gateway to provide `X-Session-Id`. If that identity is
missing, the service returns `403` instead of guessing or closing every device;
this prevents an old or partially deployed Gateway from silently leaving the
session alive.

## 3. Redis data model

`RedisTokenStore` is the only persistence adapter used by the authentication
domain. The service does not keep a session table in MySQL.

### 3.1 Per-session record

```text
session:{userId}:{sid} -> JSON SessionData
```

`SessionData` contains:

| Field | Meaning |
|---|---|
| `sid` | Independent session identifier, also carried by the access token |
| `familyId` | Refresh-token family associated with the session |
| `userAgent` | Raw client user-agent captured at login |
| `ipAddress` | Client IP captured at login |
| `country` | Optional approximate country |
| `city` | Optional approximate city |
| `startedAt` | Session creation time |
| `lastUsedAt` | Most recent successful refresh/use |

The key TTL is the refresh-token lifetime. A session that is actively used is
extended by `touchSession`; a session that is never used cannot remain in Redis
forever. The write, index insertion and index expiry are one Redis Lua
operation, so a process crash cannot leave a session key invisible to the
session-management operations.

### 3.2 Per-user index

```text
sessions:{userId} -> sorted set
member: sid
score: absolute expiry time in epoch milliseconds
```

The index is cleaned lazily when sessions are listed. Missing per-session keys
are removed from the index as well. Results are returned newest-first by
`lastUsedAt`.

The legacy `session:{userId}` key is still removed by bulk deletion and remains
understood by the Gateway during the transition from the old model. New logins
write only the per-session key and index.

When a refresh presents a matching legacy value, `findSession` accepts it and
`touchSession` migrates it to the new key/index layout while preserving the
refresh family. A legacy value for a different `sid` is ignored. This avoids a
forced logout for users whose session predates the deployment.

### 3.3 Refresh records and revocation

```text
refresh:{jti}                    -> { userId, sid, familyId }
refresh:familia-revocada:{id}    -> marker with revocation TTL
rotado:refresh:{jti}             -> family marker for reuse detection
```

The refresh record is what links a long-lived credential to one independent
session. Deleting a session alone is therefore sufficient to stop access-token
validation, while revoking its family also stops refresh and reuse of its
credentials.

Session deletion and touching are serialized with Redis scripts. A touch uses
the equivalent of `SET XX`: if a remote close wins the race first, the touch
does not recreate the key. Bulk deletion removes the keys listed in the
`sessions:{userId}` index plus the legacy `session:{userId}` key. It does not scan
the keyspace, because a SCAN walks every key in Redis inside the request.

A session that predates the deployment has no metadata, so it is listed with
`started_at` and `last_used_at` set to `null` (after the sessions with a known
last use) rather than with a placeholder date.

## 4. Private HTTP contract

These routes are under the private prefix and require a human principal with a
valid session. The service trusts the identity headers injected by the Gateway;
it does not parse or validate the JWT itself. As with every users-service HTTP
DTO, multi-word JSON fields use the `snake_case` wire contract; the Java record
components remain camelCase internally.

### `GET /api/users/auth/sessions`

Returns every non-expired session belonging to the caller, newest activity
first. The session matching `X-Session-Id` is marked with `current: true`.

Example response:

```json
[
  {
    "id": "9eefdffb-436f-4f37-9610-acdd125ce00d",
    "device": "Windows",
    "browser": "Chrome",
    "ip_address": "192.168.16.5",
    "country": null,
    "city": null,
    "started_at": "2026-10-06T20:11:26.072480591Z",
    "last_used_at": "2026-10-06T20:11:26.072480591Z",
    "current": true
  }
]
```

The browser and device labels are derived from the stored user-agent. Unknown
values are reported as `Unknown`; the endpoint never fails merely because a
client uses an unrecognised user-agent.

### `DELETE /api/users/auth/sessions/{sessionId}`

Closes one session other than the current one and returns `204 No Content`.
The operation is idempotent when the target is already absent. Trying to close
the current session through this endpoint returns a validation error; the
caller must use the normal logout route for that session.

### `DELETE /api/users/auth/sessions`

Closes every session except the one making the request and returns
`204 No Content`. The current session is never included in the deletion set.

Both remote-close operations revoke the selected refresh families and publish a
single audit event when at least one session was actually closed.

## 5. Security and ownership rules

The Gateway injects these headers after validating the access token:

| Header | Meaning |
|---|---|
| `X-Principal-Type` | `user` for a person, `service` for a service client |
| `X-User-Id` | Authenticated person's UUID |
| `X-User-Roles` | Person roles |
| `X-Session-Id` | Exact `sid` validated against Redis |

The users service requires a person principal and a non-blank session id for
all session-management endpoints. A service principal cannot list or close a
person's sessions, and requests without Gateway identity are not treated as
authenticated.

The `userId` is always taken from the Gateway principal. A caller can only
address a `sessionId` found under that same user id; the service never accepts a
user id from the request body or path.

## 6. Gateway integration contract

The Gateway must validate a person access token's `sid` against the new
per-session Redis key:

```text
session:{sub}:{sid}
```

The old `session:{sub}` lookup is retained only as a compatibility fallback for
tokens issued before the migration. A successful validation injects
`X-Session-Id`; a missing exact session produces a `401` with the
`session-closed` problem type. A token from another still-active session must
continue to pass.

The Gateway cache is deliberately short-lived. This avoids a database or Redis
round-trip on every request while preserving prompt invalidation. Tests and
manual checks should wait approximately four seconds after a logout or remote
close before interpreting a cached response.

The users service remains private and publishes no application port. Trusting
the `X-*` headers is safe only while traffic can enter through the Gateway,
which strips client-supplied identity headers and injects its validated values.

## 7. Audit event

When one or more remote sessions are closed, `SessionManagementService` writes
the event through the normal outbox publisher:

```text
event type:       SESSIONS_REMOTELY_CLOSED
event version:    1
aggregate type:   session
aggregate id:     user UUID
destination:      configured identity-audit topic
```

The payload is:

```json
{
  "userId": "...",
  "currentSessionId": "...",
  "closedSessionIds": ["...", "..."]
}
```

No event is emitted when a request repeats a close for a session that is
already absent. This keeps the audit stream meaningful and makes retries safe.

### 7.1 Ordering and failure mode

`close` and `closeOthers` delete the sessions in Redis first and write the
outbox event afterwards. Redis cannot take part in the database transaction, so
one of the two has to come first, and the order is deliberate: **closing the
session is the security action, the event is only its record.**

If the outbox insert or the commit fails after the sessions were closed, the
sessions stay closed and the audit record for that call is lost. The reverse
order would be worse: a failed Redis deletion would leave an event that says a
session was closed while it is still valid. The transaction holds no other
database write, so the window is the outbox insert and the commit only. The
caller gets an error. Repeating the request is safe, but it does not recover
the lost record: closing an already absent session is idempotent and emits
nothing. This is an accepted limit of the current design.

## 8. Tests and acceptance criteria

The implementation is covered at both service and HTTP-contract levels:

- `LoginIT.secondLoginKeepsBothSessionsActive` verifies that two completed
  logins create two distinct `sid` values and two Redis records.
- `SessionManagementServiceTest` verifies metadata mapping, current-session
  marking, current-session protection, family revocation, idempotency and
  close-all semantics.
- `SessionManagementIT` verifies listing, `204` responses, Redis deletion,
  preservation of the current session and the outbox audit payload.
- `SessionStoreIT` verifies atomic indexing, legacy-key migration, rejection of
  a mismatched legacy `sid`, no resurrection after deletion and cleanup of
  dangling keys.
- `SingleSessionRefreshIT` verifies that sessions are independent during
  refresh and that a removed session cannot refresh.
- `LogoutIT` verifies that normal logout removes only the caller's session.
- Gateway identity tests verify that `X-Session-Id` is carried into the
  authenticated principal.

The feature is complete when all of the following are true:

1. Two separate browser/device contexts can log in with the same account and
   both remain usable.
2. The sessions screen lists both records and marks only the requesting one as
   current.
3. Closing one remote session removes only that record and invalidates its
   access/refresh credentials.
4. Closing all other sessions preserves the current one.
5. Logout and password changes apply their documented scope.
6. The audit event is written through the outbox and is not duplicated by
   idempotent retries.
7. A missing or stale session is reported as `session-closed`, not as an
   invalid-password error.

## 9. Local verification runbook

With MySQL, Redis, the users service, the Gateway and the frontend stack
running locally:

1. Open the frontend in one browser context and complete login plus 2FA.
2. Open `http://127.0.0.1:8000/login` in an incognito window or another
   browser. A second tab in the same browser normally shares cookies and does
   not create an independent session.
3. Complete the second 2FA challenge with the same account.
4. Refresh `/profile/sessions` in the first context; two sessions should be
   listed and exactly one should be marked current.
5. Close the other session and wait for the Gateway cache window. The second
   context must be redirected to login on its next protected request, while the
   first context remains active.

The development stack queues email 2FA messages in `outbox_events`; no mail
server is required for this verification.

## 10. Known limits and follow-ups

None of these blocks the feature; they are written down so they are decisions
and not surprises.

- **Bulk deletion is not atomic.** `deleteSession(userId)` reads the
  `sessions:{userId}` index and then deletes. A login that completes between
  the read and the delete keeps its session key after a password change or a
  deactivation. A Lua script that removes the index members and their keys in
  one step would close the window. Planned as a follow-up.
- **No cap on concurrent sessions.** Only the login rate limit bounds how many
  sessions a user accumulates, and `GET /auth/sessions` loads all of them.
- **Audit record can be lost** in the narrow case described in section 7.1.
- **Code kept on purpose.** `TokenStore.findSessionId` and
  `ApiException.sessionSuperseded()` have no callers in this service any more.
  They are kept so that going back to a single session per user does not
  require writing them again. `findSessionId` returns the most recently used
  session when there are several, so do not use it for a new caller that needs
  a specific session.
- **Sessions that predate the deploy** are listed with null timestamps and no
  device data, and can be closed like any other. Their refresh family is not
  known, so closing one removes its session key (its next refresh then fails
  because the session no longer exists) but cannot revoke the family
  explicitly. A refresh before the close migrates them to the new layout
  (section 3.3).

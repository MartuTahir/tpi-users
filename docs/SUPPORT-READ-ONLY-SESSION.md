# Support sessions are read-only

`SupportReadOnlyInterceptor` (`shared/security`) is what keeps a platform support session from
changing anything inside the organization it is looking at.

## When it applies

All of these must hold, otherwise the request passes untouched:

1. The request is authenticated with a `GatewayPrincipal` that is a **person** (not a service).
2. The principal carries an **organization context** (`organizationId != null`).
3. The persisted account behind `principal.id()` exists, is not soft-deleted, and has **no
   organization of its own** (`organizationId == null`), that is, it belongs to the platform
   namespace.

A platform account acting inside an organization is, by definition, a support session. Members
of the organization itself (their account carries that organization) are never restricted here.

## What it allows

| Method | Result |
|---|---|
| `GET`, `HEAD`, `OPTIONS` (case-insensitive) | allowed |
| `POST` to a path ending in `/platform/support-grants/session/exit` | allowed (ends the session) |
| any other method | `ApiException.accessDenied()` (403) |

The exit route is matched by **suffix** so it works behind any gateway prefix. Only `POST` is
allowed there; `DELETE` on the same path is still denied.

## Why the account is re-read

The principal's claims come from headers and are trusted only as far as the gateway. The
restriction is decided from the persisted account so a header cannot flip a platform actor into
an organization member. An unknown or deleted actor is **not** blocked here; the endpoint's own
authorization rejects it.

Tests: `SupportReadOnlyInterceptorTest`.

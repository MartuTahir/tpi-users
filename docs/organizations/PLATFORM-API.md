# Platform organization API

These private endpoints are intended for the platform console. Person identity
comes from the gateway; Users re-reads the actor's effective permissions for
each request and requires a platform account (`organization_id` is null).

## Create and recover

`POST /api/users/platform/organizations` requires
`platform.organization.write`.

```json
{
  "slug": "engineering",
  "name": "Engineering",
  "initial_admin_email": "admin@utn.edu.ar"
}
```

Optional fields: `allowed_email_domains`, `display_name`, `logo_url`, `logo_key`,
`primary_color` and `git_link_required`. `git_link_required` (boolean) tells
whether students must link a Git provider to finish onboarding; it defaults to
`true` and can be changed later with the organization Git link setting.
Retrying a creation whose `git_link_required` (omitted counts as `true`) or branding differs from the existing organization returns `409 Conflict`.

A newly created organization returns `201 Created`; an exact retry or recovery
of an organization row without its first invitation returns `200 OK`. Reusing a
slug with a different name or first administrator returns `409 Conflict`.
The seeded TUP organization cannot be provisioned through this endpoint.

```json
{
  "id": "a3e91632-024b-42ef-9dc4-c11ab90f4c2f",
  "slug": "engineering",
  "name": "Engineering",
  "status": "ACTIVE",
  "created_at": "2026-10-17T10:00:00Z",
  "updated_at": "2026-10-17T10:00:00Z",
  "initial_admin_invitation_id": "a862a3c1-2ded-44b2-8f7a-56e53c8a6d37",
  "initial_admin_invitation": {
    "id": "a862a3c1-2ded-44b2-8f7a-56e53c8a6d37",
    "email": "admin@utn.edu.ar",
    "role": "ADMIN",
    "state": "ISSUED",
    "expires_at": "2026-10-24T10:00:00Z"
  }
}
```

The invite token is never returned by the API. Users queues the invitation
email in its notification outbox. The person keeps the `ADMIN` role label; on
successful mailbox verification, this exclusive provisioning flow also assigns
the system `ORG_ADMIN` pack. Redemption revalidates that the inviting platform
account still holds `platform.organization.write`.

The first provisioning completion writes `ORGANIZATION_CREATED` v1 to
`users.events` in the same transaction. Its proposed snake_case payload is
`{"organization_id":"<uuid>","slug":"engineering","status":"ACTIVE"}`.

## List and detail

`GET /api/users/platform/organizations?page=0&size=20` requires
`platform.organization.read`. Page numbering starts at zero, default size is
20, and the allowed size is 1 through 100. Results are ordered by creation time
descending, then slug ascending.

```json
{
  "items": [
    {
      "id": "a3e91632-024b-42ef-9dc4-c11ab90f4c2f",
      "slug": "engineering",
      "name": "Engineering",
      "status": "ACTIVE",
      "created_at": "2026-10-17T10:00:00Z",
      "updated_at": "2026-10-17T10:00:00Z",
      "initial_admin_invitation_id": "a862a3c1-2ded-44b2-8f7a-56e53c8a6d37",
      "initial_admin_invitation": null
    }
  ],
  "page": 0,
  "size": 20,
  "total_elements": 1,
  "total_pages": 1
}
```

`GET /api/users/platform/organizations/{id}` uses the same permission and
returns the single-organization response above, including the safe invitation
metadata when an invitation is linked. Unknown ids return 404.

## Suspend and reactivate

`POST /api/users/platform/organizations/{id}/suspend` and
`POST /api/users/platform/organizations/{id}/reactivate` require the separate
`platform.organization.suspend` permission. Both return `204 No Content`.
Suspension revokes active sessions and refresh families and updates the shared
Redis status immediately after commit. Reactivation updates Redis to `ACTIVE`
but never restores the old sessions; users must sign in again.
Each real status transition also writes `ORGANIZATION_SUSPENDED` or
`ORGANIZATION_REACTIVATED` v1 to `users.events` in the transaction, with payload
`{"organization_id":"<uuid>","status":"SUSPENDED"}` or
`{"organization_id":"<uuid>","status":"ACTIVE"}` respectively. The existing
`PERMISSIONS_CHANGED` invalidation is retained alongside those lifecycle events.
These new event payload shapes were sent to the event owner for agreement and
remain proposals until the owner confirms the contract.

All authorization failures return `application/problem+json` with the stable
`access-denied` type. Unknown organization ids return the `route-not-found`
type. The dedicated permission entries are additive to the Users catalogue:

| Code | Label | Description | Scope |
|---|---|---|---|
| `platform.organization.read` | Organizaciones: ver | Consultar las organizaciones y el estado de cada una desde la plataforma | `platform` |
| `platform.organization.suspend` | Organizaciones: suspender y reactivar | Suspender y reactivar una organización desde la plataforma | `platform` |

The suspension permission declares a third action and records its catalogue
reason: organization lifecycle actions require authority separate from
creating or editing organizations.

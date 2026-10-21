# Organization live status

Users keeps the authoritative organization state in MySQL and mirrors it to
Redis for the gateway's session checks. The shared key is
`organization:{organization_id}:status`, where `{organization_id}` is the
organization UUID and the value is exactly `ACTIVE` or `SUSPENDED`. The key has
no expiry.

At startup, Users publishes the current status of every organization row. This
seeds TUP as `ACTIVE` from migration V125 and restores any prior suspension
after a Redis restart. Startup fails if the status mirror cannot be written;
the gateway fails closed with a 503 when a key is missing or has an unknown
value.

Organization creation, suspension, and reactivation write the Redis mirror only
after the database transaction commits. A rolled-back change does not update
Redis. The gateway caches this value for about three seconds, which bounds how
long a warm session may continue after suspension.

Suspension also writes `PERMISSIONS_CHANGED` to the outbox in the same
transaction with `scope: "organization"` and the organization ID, then removes
all active sessions and refresh families for accounts in that organization
after commit. Reactivation keeps those sessions closed, so each person must
sign in again.

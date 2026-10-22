# Initial organization and administrator seed

Flyway migration `V159__organizations_and_user_scope.sql` idempotently seeds
the first organization, TUP, with slug `tup` and ID
`00000000-0000-4000-8000-000000000001`.
At startup, Users mirrors its `ACTIVE` state to Redis as
`organization:00000000-0000-4000-8000-000000000001:status` for the gateway.

## Platform administrator

`ADMIN_BOOTSTRAP_EMAIL` defaults to the development address configured in
`application.properties`. Set `ADMIN_BOOTSTRAP_PASSWORD` through a secrets
manager environment variable or a mounted secret file for deployments. When no
password is configured, the platform bootstrap generates one and writes it to
the startup log once; that log entry also includes the account email. Treat
startup logs containing this generated credential as sensitive and remove the
generated credential from log access as soon as it has been used. The account
requires a password change at first login.

The seed does nothing when a platform administrator already exists or the email
belongs to another active platform account.

`ADMIN_BOOTSTRAP_FIRST_NAMES`, `ADMIN_BOOTSTRAP_LAST_NAMES`, and
`ADMIN_BOOTSTRAP_ENABLED` configure the names and enable flag. The bootstrap
uses the database's active platform namespace to remain idempotent.

## First TUP administrator

Set `TUP_ADMIN_BOOTSTRAP_EMAIL` and `TUP_ADMIN_BOOTSTRAP_PASSWORD` to create the
first active `ADMIN` scoped to TUP. Supply the password through a secrets
manager environment variable or a mounted secret file. If an email is
configured without a password, startup fails before creating the account. The
service does not generate or print a password and never logs the configured
email. This seed is independent of the platform administrator seed and runs
only when no active TUP administrator exists.
`TUP_ADMIN_BOOTSTRAP_FIRST_NAMES` and `TUP_ADMIN_BOOTSTRAP_LAST_NAMES` set the
account names. This is a deployment-only bootstrap path that uses a configured
password; the invited first-organization-admin flow instead sets its own
password during registration and does not require a later password change.

The account is scoped to the existing TUP organization row, receives the
`ORG_ADMIN` system pack through the permissions front's idempotent P3a routine,
and emits the identity audit event through the transactional outbox. The first
platform `ADMIN` receives the `PLATFORM_SUPER_ADMIN` system pack through that
same routine. Bootstrap creates each pack assignment in the same transaction
as its account; reruns skip existing administrators and never add another
assignment implicitly.

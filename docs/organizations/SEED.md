# Initial organization and administrator seed

Flyway migration `V106__organizations_and_user_scope.sql` idempotently seeds
the first organization, TUP, with slug `tup` and ID
`00000000-0000-4000-8000-000000000001`.
At startup, Users mirrors its `ACTIVE` state to Redis as
`organization:00000000-0000-4000-8000-000000000001:status` for the gateway.

## Platform administrator

Set `ADMIN_BOOTSTRAP_EMAIL` and `ADMIN_BOOTSTRAP_PASSWORD` to create the first
active platform `ADMIN` on startup. It defaults to empty, so an installation
does not create an account with a repository-defined address. Supply the
password through a secrets manager environment variable or a mounted secret
file; never put it in a command line or startup log. If an email is configured
without a password, the service refuses to create the account. It does not
generate or print a password. The seed does nothing when a platform
administrator already exists or the email belongs to another active platform
account, and it never logs the configured email.
The account requires a password change at first login.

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
account names. The new administrator must change the password at first login.

The account is scoped to the existing TUP organization row, receives the
`ORG_ADMIN` system pack through the permissions front's idempotent P3a routine,
and emits the identity audit event through the transactional outbox. The first
platform `ADMIN` receives the `PLATFORM_SUPER_ADMIN` system pack through that
same routine. Bootstrap creates each pack assignment in the same transaction
as its account; reruns skip existing administrators and never add another
assignment implicitly.

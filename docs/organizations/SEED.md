# Initial organization and administrator seed

Flyway migration `V106__organizations_and_user_scope.sql` idempotently seeds
the first organization, TUP, with slug `tup` and ID
`00000000-0000-4000-8000-000000000001`.

## Platform administrator

Set `ADMIN_BOOTSTRAP_EMAIL` to create the first active platform `ADMIN` on
startup. It defaults to empty, so an installation does not create an account
with a repository-defined address. The seed does nothing when a platform
administrator already exists or the email belongs to another active platform
account. Set `ADMIN_BOOTSTRAP_PASSWORD` to supply a password; when omitted, the
service generates a one-time password and prints it once in the startup log.
The account requires a password change at first login.

`ADMIN_BOOTSTRAP_FIRST_NAMES`, `ADMIN_BOOTSTRAP_LAST_NAMES`, and
`ADMIN_BOOTSTRAP_ENABLED` configure the names and enable flag. The bootstrap
uses the database's active platform namespace to remain idempotent.

## First TUP administrator

Set `TUP_ADMIN_BOOTSTRAP_EMAIL` to create the first active `ADMIN` scoped to
TUP. This seed is independent of the platform administrator seed and runs only
when no active TUP administrator exists. Set `TUP_ADMIN_BOOTSTRAP_PASSWORD` to
supply the password; otherwise a random one-time password is printed once.
`TUP_ADMIN_BOOTSTRAP_FIRST_NAMES` and `TUP_ADMIN_BOOTSTRAP_LAST_NAMES` set the
account names. The new administrator must change the password at first login.

The account is scoped to the existing TUP organization row and emits the
identity audit event through the transactional outbox. Its `ADMIN` role does
not create permission assignments: the permission seeding and authorization
routine belong to the permissions front and are not included here.

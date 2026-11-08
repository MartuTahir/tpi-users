# Environment variables

Every variable the service reads, with its development default. The source of
truth is `src/main/resources/application.properties`; this page is the map.
Durations use ISO-8601 (`PT5M` is five minutes, `P7D` seven days).

Two profiles exist:

- **Default (development).** Everything has a fallback that works on a laptop.
- **`prod`** (`SPRING_PROFILES_ACTIVE=prod`, `application-prod.properties`).
  Environment-specific keys have **no default**, and `ProdConfigurationGuard`
  stops the service at startup, naming the keys, when one is missing or blank.

A value shown as `file / VAR` means a Vault Config Tree file with that name is
read first and the environment variable is the fallback.

## Required in production

| Variable | Meaning |
|---|---|
| `DB_URL` | MySQL JDBC URL |
| `DB_PASSWORD` (or file `db-password`) | MySQL password |
| `REDIS_HOST` | Redis host |
| `KAFKA_SERVERS` | Kafka bootstrap servers |
| `EUREKA_URL` | Service registry |
| `S3_ENDPOINT` | Object storage endpoint |
| `JWT_ACTIVE_KID` | Id of the signing key; the matching key files must be mounted. Never `dev` in production |
| `ADMIN_BOOTSTRAP_EMAIL` | E-mail of the initial ADMIN, created only when no active ADMIN exists |
| `PRIVACY_SEAL_KEY` | Base64 of 32 random bytes; encrypts sealed identities (category C). Required in prod |
| `PRIVACY_LEGAJO_PEPPER` | HMAC key of retired student numbers. Required in prod |
| `AUTHZ_SERVICE_CLIENT_SECRET` | Secret of the `users-service` client used to obtain service tokens |
| `TOTP_ENCRYPTION_KEY` (or file `totp-encryption-key`) | Required in **every** environment, see below |

## Infrastructure

| Variable | Default | Meaning |
|---|---|---|
| `SERVER_PORT` | `8082` | HTTP port. Never publish it: the gateway is the only way in |
| `MANAGEMENT_PORT` | `8083` | Actuator port |
| `DB_URL` | `jdbc:mysql://localhost:3306/users?...` | MySQL |
| `DB_USER` | `users_service` | Database user; a platform constant |
| `DB_PASSWORD` | empty | MySQL password |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis |
| `REDIS_CONNECT_TIMEOUT` / `REDIS_COMMAND_TIMEOUT` | `PT2S` | Redis timeouts |
| `KAFKA_SERVERS` | `localhost:9092` | Kafka bootstrap servers |
| `EUREKA_URL` | `http://localhost:8761/eureka/` | Service registry |
| `SCHEDULING_POOL_SIZE` | `2` | Threads for scheduled jobs |
| `MVC_ASYNC_TIMEOUT` | `PT60S` | Timeout for async requests |
| `OPENAPI_ENABLED` | `true` (dev), `false` (prod) | Swagger UI and the OpenAPI spec |
| `USERS_FRONT_URL` / `FRONT_URL` | `https://app.tpi.utn.frc` | Base URL of the frontend, used in e-mailed links |

## Keys, tokens and the first administrator

| Variable | Default | Meaning |
|---|---|---|
| `JWT_PRIVATE_KEY_PATH` | `./secrets/jwt-private.pem` | RS256 private key. `./scripts/gen-dev-keys.sh` creates a development one |
| `JWT_PUBLIC_KEYS_DIR` | `./secrets/jwks` | Public keys published at the JWKS endpoint |
| `JWT_ACTIVE_KID` | `dev` | Id of the key that signs |
| `USERS_JWT_ASSESSMENT_MAX_TTL` | `PT8H` | Longest lifetime of an assessment token |
| `COOKIE_SECURE` | `true` | `Secure` flag on the session cookies. Turn off only for plain-HTTP local runs |
| `TOTP_ENCRYPTION_KEY` / file `totp-encryption-key` | none | Base64 of 32 random bytes. The service refuses to start without it. Do not rotate by replacing the value: see `docs/runbooks/totp-lockout.md` |
| `TOTP_ISSUER` | `UTN FRC TUP` | Name shown in the authenticator app |
| `PUBLIC_REF_KEY` | empty | Key for the public reference codes |
| `ADMIN_BOOTSTRAP_ENABLED` | `true` | Create the initial ADMIN when none exists |
| `ADMIN_BOOTSTRAP_EMAIL` | `admin@frc.utn.edu.ar` | Its e-mail. Required in prod |
| `ADMIN_BOOTSTRAP_PASSWORD` / file `admin-bootstrap-password` | empty | Empty means a password is generated and logged once; the ADMIN must change it at first login |
| `ADMIN_BOOTSTRAP_FIRST_NAMES` / `ADMIN_BOOTSTRAP_LAST_NAMES` | `Admin` / `Inicial` | Names of that account |
| `TUP_ADMIN_BOOTSTRAP_EMAIL` / `_PASSWORD` / `_FIRST_NAMES` / `_LAST_NAMES` | empty / empty / `Admin` / `Inicial` | Same, for the TUP organization administrator |
| `ADMIN_BREAKGLASS_SECRET_HASH` | empty | Empty **disables** the break-glass recovery. Set it before you need it |
| `ADMIN_EMERGENCY_NOTIFICATIONS_ENABLED` | `false` | E-mail notifications for emergency recovery |
| `AUTHZ_SERVICE_TOKEN_URL` | `http://api-gateway:8080/api/users/public/auth/token` | Prod only. Where this service gets its own service token |
| `AUTHZ_SERVICE_CLIENT_ID` | `users-service` | Prod only |
| `AUTHZ_SERVICE_TOKEN_CACHE_MAX_ENTRIES` | `1000` | Prod only |
| `ORGANIZATION_ASSERTIONS_PATH` | `/registry/generated/clients.txt` | Prod only. Generated client registry |
| `USERS_SCOPE_CATALOG` | built-in list | Scopes a service client may request |
| `USERS_PERMISSIONS_CATALOG_PATH` / `USERS_PERMISSIONS_I18N_PATH` | empty / `/etc/tpi/permissions.i18n.json` | Permission catalogue and its labels. Users does not start with an invalid catalogue: `docs/runbooks/permission-catalogue.md` |

## Invitations and registration

| Variable | Default | Meaning |
|---|---|---|
| `REGISTRATION_INVITATION_TTL` | `P7D` | Lifetime of a registration invitation |
| `STAFF_INVITATION_TTL` | `168h` | Lifetime of a staff invitation |
| `STAFF_ADMIN_INSTITUTIONAL_EMAIL_REQUIRED` (also `_GESTOR_`, `_PROFESSOR_`) | `true` | Whether that role needs an institutional e-mail |
| `STAFF_INVITATION_ALLOWED_INVITERS` | `ADMIN:ADMIN,ADMIN:GESTOR,ADMIN:PROFESSOR,GESTOR:GESTOR,GESTOR:PROFESSOR` | `inviter:invited` role pairs that are allowed |
| `INVITATION_BATCH_SIZE` | `500` | Invitations processed per batch |
| `INVITATION_MAX_ENTRIES_PER_EVENT` | `500` | Entries accepted in one cohort event |
| `INVITATION_MAX_LINK_TTL` | `P30D` | Upper bound for a link's lifetime |
| `INVITATION_ATTEMPTS_TTL` | `P30D` | How long failed code attempts are remembered |
| `INVITATION_MAX_CODE_ATTEMPTS` | `5` | Wrong codes before the token is locked |
| `INVITATION_<ACTION>_MAX` / `_WINDOW` | see below | Rate limit per action |

Rate limits (`max` per `window`): `REGISTER` 10 / `PT1H`, `AVATAR` 10 / `PT1H`,
`RESEND_OTP` 3 / `PT15M`, `VERIFY_OTP` 10 / `PT15M`, `PEEK` 120 / `PT15M`,
`REDEEM` 30 / `PT15M`. Variable names are `INVITATION_REGISTER_MAX`,
`INVITATION_REGISTER_WINDOW`, and so on.

Operations guide: `docs/invitations-runbook.md`.

## Courses, Backoffice and Kafka

| Variable | Default | Meaning |
|---|---|---|
| `GATEWAY_URL` | `http://api-gateway:8080` | Base URL for calls to Courses and Backoffice, through the gateway |
| `COURSES_ROSTER_MEMBERSHIP_PATH` | `/api/course/course-cohorts/roster-membership` | Roster check endpoint |
| `COURSES_AUDIENCE` / `COURSES_ROSTER_SCOPE` | `course-service` / `course.enrollment.read` | Service token audience and scope |
| `COURSES_TIMEOUT` | `PT3S` | Timeout of that call |
| `COURSES_RECONCILE_ENABLED` | `true` | Re-check `PENDING_COURSE` students |
| `COURSES_RECONCILE_DELAY` | `PT5M` | Delay between reconciler runs |
| `COURSES_RECONCILE_MAX_ATTEMPTS` | `12` | Attempts per student |
| `COURSES_RECONCILE_BATCH_SIZE` | `50` | Students per run |
| `BACKOFFICE_PARAMETERS_PATH` | `/api/backoffice/parameters` | Global parameters endpoint |
| `BACKOFFICE_AUDIENCE` / `BACKOFFICE_SCOPE` | `backoffice-service` / `backoffice.parameters.read` | Service token audience and scope |
| `BACKOFFICE_DOMAIN_KEY` | `PAR-26` | Parameter holding the institutional domains |
| `BACKOFFICE_TRUSTED_DEVICE_KEY` | `PAR-27` | Parameter holding the trusted-device limit |
| `BACKOFFICE_TIMEOUT` | `PT3S` | Timeout of the call |
| `BACKOFFICE_REFRESH_INTERVAL` | `PT5M` | How often parameters are refreshed |
| `BACKOFFICE_MIN_READ_INTERVAL` | `PT30S` | Minimum gap between reads |
| `BACKOFFICE_CACHE_TTL` / `BACKOFFICE_STALE_GRACE` | `PT60S` / `PT5M` | Cache lifetime and how long a stale value may still be served |
| `TOPIC_USERS_EVENTS` | `users.events` | Topic this service publishes to |
| `TOPIC_NOTIFICATIONS_EVENTS` | `notifications.events` | Notification e-mails |
| `TOPIC_IDENTITY_AUDIT_EVENTS` | `identity.audit.events` | Security audit events |
| `TOPIC_COURSES_EVENTS` | `courses.events` | Consumed: enrolment validation |
| `TOPIC_ADMINISTRATION_EVENTS` | `administration.events` | Consumed: organization events |
| `COURSE_VALIDATION_*`, `INVITATION_EVENT_*`, `INVITATION_PRODUCER`, `MAIL_DELIVERY_*`, `GLOBAL_CONFIGURATION_EVENT_TYPE`, `GLOBAL_PARAMETERS_GROUP_ID` | see `application.properties` | Event type, version, producer and field names of each contract. They are a contract with the other team: do not change them alone |
| `OUTBOX_POLLER_ENABLED` | `true` | Run the outbox poller |
| `OUTBOX_POLLING_DELAY` | `PT3S` | Delay between polls |
| `OUTBOX_RETRY_WINDOW` | `PT24H` | How long a failing event is retried before it is parked |

## Storage and assets

| Variable | Default | Meaning |
|---|---|---|
| `S3_ENDPOINT` | `http://localhost:3900` | Object storage. Required in prod |
| `S3_PUBLIC_ENDPOINT` | same as `S3_ENDPOINT` | Endpoint put in URLs handed to browsers |
| `S3_REGION` / `S3_BUCKET` | `garage` / `users-avatars` | Region and avatar bucket |
| `S3_ACCESS_KEY` / `S3_SECRET_KEY` (or files `s3-access-key`, `s3-secret-key`) | empty | May stay blank and the service still starts, but avatar, banner and asset operations then fail. Set them in every real environment |
| `ASSETS_ENABLED` | `false` | Content-addressed assets |
| `S3_ASSETS_BUCKET` | `users-assets` | Assets bucket |
| `ASSETS_UPLOAD_ENDPOINT` | same as `S3_ENDPOINT` | Endpoint for uploads |
| `ASSETS_MAX_SIZE_BYTES` | `16777216` | Largest upload (16 MiB) |
| `ASSETS_ALLOWED_CONTENT_TYPES` | `image/jpeg,image/png,image/webp,model/gltf-binary` | Accepted types |
| `ASSETS_UPLOAD_TTL` | `PT1M` | Lifetime of an upload URL |
| `ASSETS_MAX_CONCURRENT_CONFIRMS` | `4` | Confirmations processed at once |
| `ASSETS_TEMP_DIR` | JVM temp dir | Scratch space |
| `ASSETS_PENDING_RETENTION` | `PT24H` | How long an unconfirmed upload is kept |
| `ASSETS_SWEEP_ENABLED` / `_INTERVAL` / `_BATCH` / `_MAX_DURATION` | `true` / `PT10M` / `500` / `PT30S` | The sweeper for unconfirmed uploads |

Design: `docs/plans/2026-10-05-users-assets-spec.md`.

## Git providers and Google

| Variable | Default | Meaning |
|---|---|---|
| `GITHUB_LINK_ENABLED`, `BITBUCKET_LINK_ENABLED`, `GITLAB_LINK_ENABLED` | `false` | Enable linking that provider |
| `<PROVIDER>_CLIENT_ID` / `_CLIENT_SECRET` / `_REDIRECT_URI` | empty | OAuth application of each provider |
| `GITHUB_SCOPE`, `GITLAB_SCOPE` | empty / `read_user` | Requested scope |
| `GITHUB_STATE_TTL` | `PT5M` | Lifetime of the OAuth `state` |
| `GITLAB_BASE_URL` | `https://gitlab.com` | Self-hosted GitLab |
| `GIT_REQUIRE_EMAIL_MATCH` | `true` | The provider account's e-mail must match |
| `GOOGLE_CLIENT_ID` | empty | OAuth client whose ID tokens are accepted for "sign in with Google" |

Flows: `docs/flujos-entrar-con-google.md`, `docs/flujos-correo-secundario.md`.

## Whitelist

| Variable | Default | Meaning |
|---|---|---|
| `WHITELIST_REQUEST_EXPIRATION_TTL` | `P7D` | A pending request expires after this |
| `WHITELIST_REQUEST_EXPIRATION_POLLING_DELAY` | `PT5M` | Delay between expiration runs |
| `WHITELIST_REQUEST_EXPIRATION_LOCK_TTL` | `PT4M` | Lock so two instances do not run it together |
| `WHITELIST_REQUEST_EXPIRATION_BATCH_SIZE` | `100` | Requests per run |
| `WHITELIST_REQUEST_EXPIRATION_JOB_ENABLED` | `true` | Turn the job off |

## Access history, devices and client IP

| Variable | Default | Meaning |
|---|---|---|
| `APP_GEO_DATABASE_PATH` | `geo-data/dbip-city-lite.mmdb` | DB-IP Lite file. Blank means "not configured" |
| `APP_GEO_AUTO_DOWNLOAD` | `true` (dev), `false` (prod) | Download the file by itself. In prod it is provisioned with the deployment |
| `APP_GEO_REFRESH_AFTER` / `APP_GEO_CHECK_EVERY` | `P30D` / `PT24H` | Renewal age and how often it is checked |
| `USERS_LOGIN_HISTORY_RETENTION` | `P30D` | Logins older than this are deleted. Whole days, at least one |
| `USERS_LOGIN_HISTORY_PURGE_INTERVAL` | `PT24H` | Delay between purges |
| `USERS_LOGIN_HISTORY_PURGE_BATCH_SIZE` | `1000` | Rows per delete |
| `USERS_LOGIN_HISTORY_PURGE_ENABLED` | `true` | Turn the purge off |
| `USERS_LOGIN_HISTORY_ALERTS_ENABLED` | `false` | E-mail alert on a login from somewhere new |
| `USERS_DEVICE_HISTORY_RETENTION` / `_COOKIE_TTL` | `P365D` | Device history retention and cookie lifetime |
| `USERS_DEVICE_HISTORY_MAX_IDS_PER_LOOKUP` | `50` | Device ids accepted per lookup |
| `USERS_TRUSTED_DEVICE_TTL` | `P10D` | Lifetime of a trusted device |
| `USERS_TRUSTED_DEVICE_DEFAULT_MAX` / `_HARD_MAX` | `5` / `10` | Default and absolute limit of trusted devices per user |
| `USERS_TRUSTED_DEVICE_REUSE_MARKER_TTL` / `_REUSE_GRACE` | `PT48H` / `PT10S` | Theft-detection window and grace period |
| `APP_CLIENT_IP_TRUSTED_PROXIES` | `172.16.0.0/12,127.0.0.1/32,::1/128` | CIDR ranges whose `X-Real-IP` / `X-Forwarded-For` are believed. Blank trusts nobody |
| `APP_HTTP_MAX_BODY_BYTES` | `262144` | Largest request body |
| `APP_HTTP_TERMS_VERSION_MAX_BODY_BYTES` | `1048576` | Same, for publishing a terms version |

Details of the geolocation and retention behaviour: `README.md`.
Geolocation by [DB-IP](https://db-ip.com), licensed
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

## Organizations

| Variable | Default | Meaning |
|---|---|---|
| `USERS_ORGANIZATION_STATUS_RECONCILIATION_ENABLED` | `true` | Reconcile the live status cache with the database |
| `..._INTERVAL` | `PT30S` | Delay between runs |
| `..._BATCH_SIZE` | `200` | Organizations per run |
| `..._LOCK_TTL` | `PT2M` | Cross-instance lock |

See `docs/organizations/CONFIGURATION.md` and `docs/organizations/STATUS.md`.

## Fixed values (no dedicated variable)

These are set in `application.properties` with no `${VAR}` placeholder, so they
are not meant to differ per environment. Spring's relaxed binding still lets
you override any of them (`users.otp.max-attempts` becomes
`USERS_OTP_MAX_ATTEMPTS`), but change them in the file when the product
decision changes.

| Property | Value | Meaning |
|---|---|---|
| `users.otp.activation-ttl` | `PT30M` | Lifetime of an activation code |
| `users.otp.two-factor-ttl` | `PT5M` | Lifetime of a second-factor code |
| `users.otp.max-attempts` | `5` | Wrong codes before it is invalidated |
| `users.ratelimit.login-max-failures` / `login-window` | `5` / `PT15M` | Failed logins before the lockout |
| `users.ratelimit.reset-max-requests` / `reset-window` | `3` / `PT15M` | Password-reset requests |
| `users.ratelimit.twofactor-max-challenges` / `twofactor-window` | `5` / `PT15M` | Second-factor challenges |
| `users.ratelimit.activation-max-requests` / `activation-window` | `3` / `PT15M` | Activation resends |
| `users.ratelimit.manage-max-failures` / `manage-window` | `5` / `PT15M` | Signed-in TOTP operations (setup, confirm, disable, regenerate) |
| `users.ratelimit.replay-max-attempts` / `replay-window` | `20` / `PT15M` | Replay checks of a six-digit code, with a looser budget of its own |

The lockout back-off (`users.ratelimit.lockout.base`, `max`, `strike-ttl`),
pagination limits (`users.pagination.*`) and the rest live in the
`*Properties` classes under `src/main/java/.../config/`.

## Data-subject rights (privacy)

| Variable | Default | What breaks without it |
|---|---|---|
| `PRIVACY_SEAL_KEY` | none | Base64 of 32 bytes. Encrypts justifications, rectification values and contacts. Without it, privacy writes that carry free text fail with an error |
| `PRIVACY_EVENTS_PUBLISH_ENABLED` | `false` | While false, privacy events wait in `privacy_pending_events` (PENDING_PUBLICATION). Turn on once `privacy.events` is approved and created |
| `TOPIC_PRIVACY_EVENTS` | `privacy.events` | Destination topic of the privacy events |
| `PRIVACY_ZONE` | `America/Argentina/Cordoba` | Zone in which an organization counts its business days for deadlines |
| `PRIVACY_TEMPLATES_PUBLISH_ENABLED` | `false` | Publishing retention templates is refused until PP-12 (notifying members) is resolved |
| `users.privacy.elevation-minutes` | `10` | How long a privacy elevation lasts |

MySQL needs `--log-bin-trust-function-creators=1` (the audit-chain triggers are created by the application user).

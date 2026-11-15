# TPI

Este proyecto es parte del Trabajo Práctico Integrador (TPI) realizado durante el año 2026, 
de la asignatura Programación IV y Metodología de Sistemas II de la carrera 
"Tecnicatura Universitaria en Programación" de la 
"Universidad Tecnológica Nacional - Facultad Regional Córdoba".


## Build local de la imagen Docker

El `Dockerfile` **no compila**: copia `target/*.jar` (`ARG JAR_FILE=target/*.jar`). El pipeline `build-and-push` ejecuta `mvn package` antes de construir la imagen. Para construirla en local hay que hacer lo mismo, cada vez que cambie el código:

```bash
./mvnw -f authz-starter/pom.xml install   # una sola vez: authz-starter:0.2.0 no está en Maven Central
./mvnw -DskipTests package                # genera target/tpi-users-<version>.jar
docker build -t tpi-users .               # o docker compose build, si lo usás desde un compose
```

Si `target/` tiene un JAR viejo, la imagen se construye **sin avisar** con el código viejo. Si no hay ningún JAR, el build falla con `failed to solve: lstat /target: no such file or directory`.

## Required before the service starts: the TOTP encryption key

The authenticator-app second factor stores each secret encrypted, and the service
**refuses to start without the key**, in every environment, even where nobody uses
TOTP: a missing key is found at start-up, not on the day someone enrols. There is
deliberately no default.

| Source (first one found wins) | Meaning |
|---|---|
| file `totp-encryption-key` | Vault Config Tree, how production gets it. Secret `secret/tpi/identity/totp`. |
| `TOTP_ENCRYPTION_KEY` | Environment variable, for a local run or a server without Vault. |

- The value is **base64 of 32 random bytes**. `./scripts/gen-dev-keys.sh` makes one for
  development in `secrets/totp.key`.
- Production: it has to be in Vault before this version is released, and
  `vault-agent-users` has to be recreated. The wiring lives in `tpi-system-compose`
  (tpi-system-compose#231, tracked in tpi-system-compose#230). This repo's
  `.compose/docker-compose.yml` is an empty placeholder and holds nothing.
- Do not rotate it by replacing the value: the stored secrets are encrypted with it and
  would stop decrypting. See `docs/runbooks/totp-lockout.md`.

## Access history: location of a login (HU #4068)

Every successful login is recorded in `login_history` (date, IP, user agent).
The country and city are derived from the IP with a **local** DB-IP Lite
database, so the IP never leaves the platform.

**Nobody has to run anything.** Once the service is up it downloads the
database by itself if it is missing, and renews it when it is older than 30
days, on a thread of its own: it never delays startup or a login. Until the
file exists the location is simply left empty, and if a download fails the
service logs a warning and retries on the next check.

| Variable | Default | Meaning |
|---|---|---|
| `APP_GEO_DATABASE_PATH` | `geo-data/dbip-city-lite.mmdb` | Where the file lives. Mount a volume here to keep it across restarts; without one it is downloaded again on each start (about 120 MB). |
| `APP_GEO_AUTO_DOWNLOAD` | `true` | `false` to never download. Then place a `.mmdb` file at the path yourself, or leave the location empty. |
| `APP_GEO_REFRESH_AFTER` | `P30D` | Age after which the file is renewed. DB-IP publishes monthly. |
| `APP_GEO_CHECK_EVERY` | `PT24H` | How often the age is checked. |

- A blank `APP_GEO_DATABASE_PATH` means "not configured": nothing is loaded or
  downloaded.
- The service needs outbound HTTPS to `download.db-ip.com`. Only the public
  database is downloaded; no IP is ever sent.
- The file is **not committed** (`geo-data/` is git-ignored).
- A downloaded file goes in next to the database and replaces it only after it
  passes a check **and opens as a database**; the old file is kept aside while
  that is verified and put back if the new one cannot be read. A failed,
  truncated or stalled download (it is cut after 15 minutes) never breaks a
  working database.
- On Windows a renewal cannot rename the file while the service has it open:
  it logs `GEO_UPDATE_SKIPPED` and does not download. Delete
  `geo-data/dbip-city-lite.mmdb` and restart to renew it. Linux containers,
  where this is deployed, are not affected.
- `./scripts/download-geo-db.sh` still downloads it by hand, e.g. for a machine
  with `APP_GEO_AUTO_DOWNLOAD=false`.
- Tests never download it. `MmdbGeoLocatorTest` and `LoginHistoryGeoIT` run only
  where the file exists.

### How long a login is kept (#131)

Logins older than the retention are **deleted for good** by a scheduled purge,
because the IP and location are sensitive. `GET /api/users/me/access-history`
returns the retention as `retention_days`, so the frontend never hardcodes it.

| Variable | Default | Meaning |
|---|---|---|
| `USERS_LOGIN_HISTORY_RETENTION` | `P30D` | Age after which a login is deleted. Whole days only, at least one (`P1D`, `P30D`, `PT48H`); anything else, like `PT12H` or `P1DT12H`, stops the service at startup. |
| `USERS_LOGIN_HISTORY_PURGE_INTERVAL` | `PT24H` | Delay between purge runs. The first run is right after startup. |
| `USERS_LOGIN_HISTORY_PURGE_BATCH_SIZE` | `1000` | Rows deleted per statement. Small batches keep logins and history reads from waiting on locks. |
| `USERS_LOGIN_HISTORY_PURGE_ENABLED` | `true` | `false` to stop purging. |

- Changing the retention needs no code change: the next run uses the new value.
- The batch roster's `last_login_at` (`POST /api/users/by-emails`) comes from
  the profile's last access, not from this table, so the purge does not erase it.

### Where the recorded IP comes from

`X-Real-IP` and `X-Forwarded-For` can be sent by anyone, so they are believed
only when the request really comes from a trusted proxy, judged by the TCP peer
(`request.getRemoteAddr()`), not by the header's name:

| Variable | Default | Meaning |
|---|---|---|
| `APP_CLIENT_IP_TRUSTED_PROXIES` | `172.16.0.0/12,127.0.0.1/32,::1/128` | Ranges (CIDR) whose forwarding headers are believed. Same default as the gateway's `trusted-proxies`. Blank trusts nobody. A malformed entry stops the service at startup. |

- From a trusted peer, `X-Real-IP` wins (nginx sets it, a client cannot
  overwrite it). Without it, `X-Forwarded-For` is read from the right, skipping
  trusted proxies, because its left end is whatever the client chose to send.
- From any other peer the headers are ignored and the peer's own address is
  recorded, so a request that reaches the service directly cannot choose it.
- The value must be a real IPv4 or IPv6 address; anything else (`999.1.1.1`,
  `deadbeef`, `1.2.3.4:8080`, a host name) is discarded, never stored.
- If the proxies are on a network outside the default range (for example
  `192.168.0.0/16`), set the variable, or every login is recorded with the
  proxy's address.

Geolocation by [DB-IP](https://db-ip.com), licensed
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Keep this
attribution in the docs and next to any screen that shows the location.

## Production profile (`SPRING_PROFILES_ACTIVE=prod`)

`application.properties` is the development configuration. The `prod` profile
(`application-prod.properties`) has **no defaults** for anything that depends on
the environment, and `ProdConfigurationGuard` stops the service at startup,
naming the keys, when one is missing or blank.

| Variable | Purpose |
|---|---|
| `DB_URL`, `DB_PASSWORD` (or the Vault file `db-password`) | MySQL |
| `REDIS_HOST` | Redis |
| `KAFKA_SERVERS` | Kafka bootstrap servers |
| `EUREKA_URL` | Service registry |
| `S3_ENDPOINT` | Object storage (`S3_PUBLIC_ENDPOINT` and `ASSETS_UPLOAD_ENDPOINT` default to it) |
| `JWT_ACTIVE_KID` | Id of the signing key; the matching key files must be mounted |
| `ADMIN_BOOTSTRAP_EMAIL` | Email of the initial ADMIN, created only when no active ADMIN exists |

Optional, deliberately not enforced by the guard:

| Variable | Default | Note |
|---|---|---|
| `DB_USER` | `users_service` | A platform constant: the database user is provisioned with that name in every environment |
| `ADMIN_BREAKGLASS_SECRET_HASH` | empty | Empty **disables** the break-glass recovery (recreating an ADMIN when none is left). Set it before you need it: if the last ADMIN is deleted and no hash is configured, recovery is not possible |

Off by default in prod: Swagger UI and the OpenAPI spec (`OPENAPI_ENABLED=true`
switches them on) and the geolocation database download
(`APP_GEO_AUTO_DOWNLOAD=true`). If `ADMIN_BOOTSTRAP_PASSWORD` is not set, a
password is generated and logged once; the ADMIN must change it on first login.

### Operator decisions before launch

Not enforced by the guard; each one is a deployment policy, not a default the service picks for you.

- **Storage credentials.** `S3_ENDPOINT` is required, but `S3_ACCESS_KEY` / `S3_SECRET_KEY` (or the Vault files `s3-access-key` / `s3-secret-key`) may stay blank. Without them avatar, banner and asset operations fail at runtime while the service still starts. Set them in every real environment.
- **Bootstrap password in logs.** With `ADMIN_BOOTSTRAP_PASSWORD` unset, the generated ADMIN password is logged once in clear text. Either set the variable from your secret store, or restrict access to and retention of the first-boot logs and rotate the password at first login.
- **Signing key id.** The guard only checks that `JWT_ACTIVE_KID` is non-blank, so `dev` would be accepted. Use the id of a production key; rejecting `dev` in the guard is a separate decision.
- **Break-glass recovery.** See `ADMIN_BREAKGLASS_SECRET_HASH` above: empty means no emergency recovery.

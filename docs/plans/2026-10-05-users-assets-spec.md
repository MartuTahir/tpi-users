# Content-addressed asset storage — design spec

Issue: 2026-P4-BE/tpi-users#90. Depends on tpi-system-compose#102 (done: bucket
`users-assets`, 5 GiB quota, read/write for the existing `users-service` key,
CORS `GET`/`HEAD`, no lifecycle rule).

Status: **IMPLEMENTED on branch feature/users-assets-sha256** — see DEC-51.
Decision record to be added as `DEC-51` in `docs/SPEC-users-service.md`.

## 1. Goal

`users-service` becomes the platform's asset store. A microservice with a
service identity uploads a file and gets back a stable `hash` (sha256 of the
bytes). Anyone can read the file by that hash. No microservice ever holds a
Garage credential; `users-service` is the only owner of the bucket.

## 2. Decisions (do not re-open without technical evidence)

| # | Decision | Why |
|---|---|---|
| D1 | Upload is two steps, like avatars: request → presigned PUT straight to Garage `:3900` → confirm. | Bytes must not cross nginx (`client_max_body_size 2m`) or the gateway. |
| D1a | The upload URL is presigned against a **dedicated, caller-reachable endpoint**: `users.assets.upload-endpoint`, default `${users.storage.endpoint}` (the internal `http://garage:3900`). It is never `users.storage.public-endpoint`. A second `S3Presigner` bean serves assets; the avatar presigner stays browser-only. | Verified on sv-tpi: the public endpoint is a MagicDNS tailnet name that plain containers cannot resolve. The calling microservice must share a network with Garage; that is a deployment concern (§6). |
| D2 | **The service computes the sha256 itself at confirm time.** The client never declares a hash. | Garage's ETag is MD5 (`<md5>-N` for multipart); `HEAD` cannot prove sha256. |
| D3 | Confirm streams the pending object into a bounded temp file, hashes **that file**, then publishes **those same bytes** to `assets/<hash>` with `PutObject` (`RequestBody.fromFile`). It never uses server-side copy after hashing. | The presigned PUT stays valid until it expires and can overwrite `pending/…` between hash and copy. |
| D3a | Temp-file discipline: `HEAD` first as an early reject; then `GetObject` read with a hard cap of `maxSize + 1` bytes; hash only after EOF and length validation; stream closed and temp file deleted in `finally`; the temp file name never contains the key; at most `users.assets.max-concurrent-confirms` (default 4, **per instance**) confirms run at once; a confirm that cannot get a slot **immediately** is refused with 429 `asset-busy` and `Retry-After` (no waiting: a queued request would hold a gateway permit). The temp directory is injected so tests use `@TempDir`. | Bounds disk and memory per request and in aggregate. 429 is not a failure code for the gateway circuit breaker (500/502/503/504 are). |
| D4 | No database table. The pending key is `pending/<serviceId>/<uuid>`. `<serviceId>` is the caller's id **lower-cased** and must be non-null and match `[a-z0-9-]{1,64}` (the registry seeder already enforces `^[a-z0-9-]+$`), otherwise the request is 403 `access-denied`. Confirm parses the fixed key shape, compares the segment as a literal string (never interpolated into a regex) with the caller's normalized id, and requires a canonical UUID. | Same ownership pattern as avatars; avoids a migration. `client_id` is case-insensitive in MySQL and the token carries the submitted spelling, so normalizing keeps upload and confirm consistent; the character set excludes `.`/`..` and `/`. |
| D5 | **The content type is a function of the bytes.** Confirm sniffs the temp file: JPEG `FFD8FF` (3 bytes), PNG `89504E470D0A1A0A` (8), WebP `RIFF????WEBP` (12), GLB = `glTF` magic + `version == 2` + header `length == file size` + first chunk header of type JSON (`0x4E4F534A`) whose length fits in the file (at least 20 bytes). No semantic image or glTF validation. The sniffed type must equal the pending object's stored `Content-Type` — the type declared at upload-url, signed into the PUT and enforced by Garage, read with the `HEAD` of D3a — else the object is deleted and the answer is `invalid-asset`. | Garage has **no conditional PUT** (v2.3.0 ignores `If-None-Match`; upstream confirms it is impossible with its CRDT model), so "first confirm wins" cannot be enforced. A canonical type per byte sequence makes concurrent confirms of identical bytes write identical objects: no race to lose. |
| D5a | `assets/<hash>` is immutable and never deleted. If it exists, confirm skips the write; after a write, the response is built from what is stored (final `HEAD`). | Idempotent and deduplicated by construction. |
| D6 | Allow-list (configurable `users.assets.allowed-content-types`): `image/jpeg`, `image/png`, `image/webp`, `model/gltf-binary`. The list must be a subset of the types the sniffer implements; a startup check fails otherwise (adding a type means adding its signature and a test). HTML, SVG, JS and similar are never allowed. Public reads send `X-Content-Type-Options: nosniff`. | The public GET is served from the platform's origin; an allowed `text/html` would be stored XSS. |
| D7 | Max size configurable, default 16 MiB (largest known model 4.8 MB). The declared size is signed into the presigned PUT, so **Garage itself rejects a PUT whose length or type differs** from what was requested (pinned by `AvatarStorageIT`). Confirm re-checks the real byte count (1 – max). | Two lines of defence; the confirm check also covers an object overwritten after the PUT. |
| D8 | Abandoned `pending/` objects are removed by a scheduled sweep: paginated `ListObjectsV2` under `pending/` with continuation tokens, deletes objects older than `users.assets.pending-retention` (default 24 h), at most `users.assets.sweep-batch` (default 500) per cycle, tolerates per-key failures, runs only when storage is configured and `users.assets.sweep-enabled` is true (default true; tests disable it). No distributed lease: deletions are idempotent. Budgeted against the 2-thread scheduler pool (`spring.task.scheduling.pool.size`): fixed delay (default 10 min) and a **wall-clock limit per cycle** (default 30 s) checked between operations, so a slow Garage cannot hold a scheduler thread; the next cycle resumes. | Compose#102 deliberately created `users-assets` without a lifecycle rule. |
| D9 | Public read goes **through** `users-service` (Garage has no anonymous access). | Verified live: anonymous `GET` on Garage answers 403. |
| D10 | Request logs keep the public hash in the URI. Pending keys, presigned URLs, tokens and bodies are never logged. | A hash is the public, cacheable identifier of the object (it is in every URL); it is not a secret. AGENTS rule 7 concerns bodies, tokens and the `Authorization` header. |
| D11 | **Release gate.** All asset routes and behavior beans (service, controllers, sweeper, upload presigner) are conditional on `users.assets.enabled` (default `false`); the `AssetProperties` record is always bound, its defaults are valid, so the gate-off context starts unchanged. Compose turns it on only after the gateway work in §6 (rate limit, concurrency lane, separate circuit breaker for asset routes) is deployed and a saturation test shows login/refresh still work. | The gateway's `users-service` bulkhead (64 permits, no wait) and circuit breaker (500/502/503/504, window 20 / 50%) are shared with login; anonymous slow reads or a Garage outage could otherwise take identity APIs down. This repo cannot fix that, so it must not ship enabled. |
| D12 | Status codes avoid feeding the shared breaker where the failure is not a service fault: confirm saturation is 429 `asset-busy` (D3a); quota exhaustion is 507 `storage-quota-exceeded` when Garage's refusal is identifiable (verified by `AssetStorageIT` against v2.3.0), otherwise it stays 503 `storage-unavailable`. Real storage outages remain 503. | Retrying a full quota cannot succeed; clients and alerts need a distinct type. |

## 3. API contract

Private routes live under `${app.api.private-path}`; the public one under
`${app.api.public-path}`. Every error is `application/problem+json` with a `type`.
Authentication errors on private routes: 401 `not-authenticated` when there is no
identity; 403 `access-denied` for a service without the scope or an active person;
a person in a gated state (pending account, password change, onboarding) gets that
gate's own type, as on every other private route. Service principals skip the gates.

### 3.1 `POST /assets/upload-url`
- Auth: service principal holding authority `users.assets.write`.
- Body: `{ "contentType": string, "size": integer }`.
- 200: `{ "url": string, "key": string, "expiresAt": instant }`. `url` is a presigned PUT (TTL 1 minute) signed for the exact `Content-Type` and `Content-Length`.
- 400 `validation` / `invalid-asset`: missing fields, content type not allowed (the detail renders the configured allow-list), size outside 1 byte – max.
- 503 `storage-unavailable`: storage not configured, or signing fails. **Signing is local: a 200 does not prove Garage is reachable**; an outage shows up on the PUT or on confirm.

### 3.2 `POST /assets/confirm`
- Auth: as above.
- Body: `{ "key": string }`.
- 200: `{ "hash": string, "size": integer, "contentType": string }`.
- 400 `asset-not-uploaded`: nothing at `key`. 400 `invalid-asset`: size out of range, or bytes do not match an allowed type, or the sniffed type differs from the pending object's stored type; the pending object is deleted.
- 403 `access-denied`: `key` does not match the pattern or does not belong to the caller.
- 429 `asset-busy` with `Retry-After`: no confirm slot available (D3a).
- 507 `storage-quota-exceeded`: Garage refused the write because the bucket quota is exhausted (D12). Quota exhaustion on the client's own direct PUT surfaces as Garage's native error, outside this contract.
- 503 `storage-unavailable`: storage unreachable or configuration missing (logged without the key).

### 3.3 `GET` and `HEAD /assets/{hash}` (public, anonymous)
- `hash` must match `[0-9a-f]{64}`; anything else is 404 `asset-not-found`. (A path that cannot bind a single segment, such as `/assets/a/b`, keeps the generic `route-not-found`.)
- 200: object bytes, `Content-Type` and `Content-Length` as stored, `ETag: "<hash>"`, `Cache-Control: public, max-age=31536000, immutable`, `X-Content-Type-Options: nosniff`.
- 304 when `If-None-Match` equals the ETag **and the object exists**: when that header is present the handler first calls `HeadObject`; an unknown hash is always 404, conditional or not.
- `HEAD` has an explicit handler that calls `HeadObject` and returns the same headers (and the same 304/404/503 rules) with no body; it never opens a `GetObject` stream.
- 404 `asset-not-found`: unknown or malformed hash.
- 503 `storage-unavailable`: storage failure **before the response is committed**. For `GET` the handler calls `GetObject` eagerly (in `AssetService.open`), then returns a `ResponseEntity<StreamingResponseBody>` whose body only copies the open stream and closes it in `finally`. A failure after the first byte can only abort the response.
- Logging: the request-log line reflects the committed headers (the filter runs once, before the async body). The streaming callback does not rely on MDC: it captures `requestId`/`traceId` beforehand and, if the transfer aborts, writes one separate warn line carrying them (no key, no URL).
- Timeout ordering invariant: `spring.mvc.async.request-timeout` (pinned, default 60 s) > gateway per-route timeout > nginx read timeout. Raising the gateway timeout (#38) above 60 s requires raising this property too.
- No listing, no metadata endpoint, no bucket information in any response.

## 4. Components (package `users`, English identifiers)

- `AssetProperties` (`users.assets.*`): `enabled` (D11), bucket (`${S3_ASSETS_BUCKET:users-assets}`, independent of the avatar-only `users.storage.bucket`), upload endpoint, max size, allowed types, upload TTL, max concurrent confirms, pending retention and sweep batch. The interval is read by `@Scheduled` from `users.assets.sweep-interval`; the record is always bound while behavior beans, routes and the `assetsPresigner` are gated. Region and credentials are reused from `users.storage.*`; every asset S3 call uses `AssetProperties.bucket`.
- `StorageConfig`: add the `assetsPresigner` bean (D1a). Both presigner beans are named and injected with explicit qualifiers (avatar → `publicEndpoint`, asset → `uploadEndpoint`).
- `AssetService`: `requestUpload(serviceId, contentType, size)`, `confirm(serviceId, key)`, `open(hash)`.
- `AssetController` (write routes) and `PublicAssetController` (read route).
- `AssetSweeper`: scheduled sweep (D8).
- `ApiException` factories + `ErrorTypes`: `invalid-asset`, `asset-not-uploaded`, `asset-not-found`, `asset-busy` (429, with `retryAfterSeconds` as `tooManyAttempts` does), `storage-quota-exceeded` (507). Generalize the `storage-unavailable` detail to "The object storage is not available. Try again later." so it no longer says "avatar".
- `OpenApiConfig`: add a service-token security scheme for the two write operations (documenting scope `users.assets.write`, audience `users-service`); the public GET stays anonymous.
- `application.properties`: `users.assets.*` defaults; add `users.assets.write:users-service` to the default `users.scopes.catalog`.
- Docs: `DEC-51`; `docs/SPEC-users-service.md` §10.2 (scope catalogue) and §14.1/§14.2 (endpoint tables); README/AGENTS only if they list endpoints.

## 5. Constraints that must hold

- `users` never imports `auth` internals, Redis, or JWT resource-server classes (`ArchitectureTest`).
- No pending keys, presigned URLs, tokens, credentials or bodies in logs.
- No ports published; no deployment files in this repo.
- Everything in English except user-facing text.
- Nothing is deleted except pending and invalid uploads.
- Capacity: 5 GiB holds about 320 objects of 16 MiB. Quota exhaustion surfaces as 507 (§3.2); monitoring and growth policy are operational (§6).

## 6. Out of scope here (tracked elsewhere)

| Item | Where |
|---|---|
| Add `users.assets.write:users-service` to the deployed `USERS_SCOPE_CATALOG`; grant the scope to the Roadmap service client | tpi-system-compose (registry + `seed-service-client-v2.sh`) |
| `S3_ASSETS_BUCKET=users-assets` env on the users service; make the uploading microservice's network able to reach `garage:3900` (or set `users.assets.upload-endpoint` to a reachable name) | tpi-system-compose |
| Per-route gateway timeout for `/api/users/public/assets/**` **and** `/api/users/assets/**` (confirm hashes up to 16 MiB inside the route's time limit) | tpi-api-gateway#38 |
| **Release prerequisite (D11):** rate limit, a separate concurrency lane **and** a separate circuit breaker for `/api/users/public/assets/**` and `/api/users/assets/**`. Today the generated users-service route has 64 permits with no wait and a breaker counting 500/502/503/504 (window 20, 50%), all shared with login | tpi-api-gateway (new issue; number to be linked here when opened) |
| Edge `proxy_read_timeout` for the public path, only if cold reads time out | tpi-system-compose#102 item 5 |
| Quota monitoring and growth policy for `users-assets`; set `users.assets.enabled=true` only after the gateway prerequisite | tpi-system-compose / operations |

## 7. Testing strategy

- Unit `AssetServiceTest` (mocked S3, `@TempDir`): type/size validation, key ownership (null id, `/`, `.`/`..`, upper-case variant of the same id, other service's key), sniffing (each type, mismatch, garbage, truncated GLB, `glTF`-prefixed junk, GLB with bad version/length/first chunk), allow-list startup check, dedup, missing object, temp file always deleted, immediate 429 when no slot.
- Integration with real Garage v2.3.0 (pattern of `AvatarStorageIT`), `AssetStorageIT`: the fixture creates and grants **`users-assets`** and sets `users.assets.bucket`; unique keys per test. Cases: happy path; same bytes twice → same hash, one object; same bytes declared with two different (allowed) types → rejected by sniff, same stored type; bytes overwritten between upload and confirm; PUT with wrong length rejected by Garage; disallowed type; unknown and malformed hash; `If-None-Match` → 304 for a stored hash and 404 for an unknown one; explicit `HEAD` (stored, unknown, conditional) never calls `GetObject`; headers; upload to the assets presigner endpoint works. Garage-down is tested with an isolated client pointed at a closed port, never by stopping the shared fixture. Also verify against v2.3.0 how a quota refusal looks, to decide the 507 mapping (D12).
- Security `AssetControllerIT`: service with scope, service without scope, active person, anonymous; null/odd service id; scope issuance for the new audience in `ClientCredentialsIT`.
- `AssetControllerIT` pins all three asset paths and asserts operation security (write) and anonymity (GET). `ArchitectureTest` stays green.
- Sweeper: unit test with fake clock and fake lister (pagination, batch limit, wall-clock limit, per-key failure, retention); a slow fake storage must not delay outbox ticks; `ApplicationContextRunner` test for registration and the `users.assets.sweep-enabled=false` case; the unrelated IT contexts disable the sweep.
- Streaming: a storage failure before commit yields problem+json 503; exactly one request-log line is written; an abort after the first byte writes the separate warn line with `requestId`/`traceId`.
- Gate: with `users.assets.enabled=false` (default) none of the routes or beans exist; all asset tests set it to true.

## 8. Review outcome (kept for traceability)

Round 1 accepted: dedicated upload endpoint (D1a), service id validation (D4), content type from bytes (D5), temp-file bounds (D3a), eager `GetObject` (§3.3), sweeper bounds (D8), service OpenAPI scheme, generalized 503 detail, SPEC §10.2/§14 updates, gateway rows (§6), test additions. Rejected: logging `{hash}` instead of the hash (D10; both round-2 reviewers agreed). Dropped: confirm-time declared-size comparison (D7).

Round 2 accepted: release gate and breaker-aware status codes (D11, D12), 304 only for existing objects, explicit `HEAD`, GLB structural check, sniffer/allow-list consistency, declared type read from the pending object, service-id normalization, sweep wall-clock limit, immediate 429, per-instance wording, injected temp dir, qualified presigners, timeout invariant, abort logging. Partially accepted: async request logging (the filter is not changed; abort gets its own line).

Facts established: Garage v2.3.0 ignores `If-None-Match` on PutObject (no conditional create); `@Scheduled` is in use (`OutboxPoller`, `PendingCourseReconciler`, `WhitelistRequestExpirationJob`) with test patterns to copy; all 12 live service ids match `^[a-z0-9-]+$`.

## 9. Open items to settle during implementation

1. Exact Garage v2.3.0 response for a quota refusal (decides 507 vs 503, D12).
2. Per-operation S3 client timeouts for the sweeper: set on the shared client only if it does not change avatar behavior; otherwise rely on the wall-clock limit.
3. Gateway issue number for the §6 prerequisite (to be opened by the owner; this repo's work ships disabled until then).

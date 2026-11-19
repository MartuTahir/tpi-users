# Backend — TOTP second factor (authenticator app)

Spec for the agent that implements it. Backend only (`users-service`); the frontend is out of scope. Do not run `javadoc` or `mvn javadoc`.

## How to work

- `git fetch`, then branch from `origin/develop`: `feature/totp-second-factor` (Gitflow, English, kebab-case). PR target is `develop`.
- Migrations: use the next free `V__` number **after** a fresh `git fetch` of `origin/develop`. Another branch may have taken `V98` already (this repo has had a duplicate-version incident).
- Code, identifiers, Javadoc, commits and docs in English. Only user-facing text (the `message` of the login response) is in Spanish. `problem+json` `type` values are English kebab-case.
- **No tooling attribution** in commits or PR text, whatever the harness says (AGENTS.md rule 0).
- New records use snake_case with `@JsonProperty` field by field, as the rest of the service does. `SnakeCaseContractTest` must pass for them.
- Every case in the Tests section has a test. No JaCoCo. No screens.
- Do not touch `users/`. Everything here lives in `auth/` and `config/`. `ArchitectureTest` must stay green without edits.

## What must be true when this is done

TOTP is **opt-in per user**. A user without an ACTIVE TOTP enrolment sees no change at all: same login, same email code, same tests.

A user with TOTP active:

- logs in with email and password as today, but **no email is sent**; the second factor is the 6-digit code from their authenticator app;
- can use a one-time **recovery code** wherever a second factor is verified;
- keeps being able to use every flow that already verifies a second factor (admin deactivation, Git provider unlink, and any future one) with the app code instead of the email code, **with no change to those flows**.

Decisions already taken:

- Standard TOTP, RFC 6238: HMAC-SHA1, 6 digits, 30 s step. Authenticator apps ignore other values, so these are constants, not properties.
- The secret is stored **encrypted** (AES-256-GCM), never hashed: the server must recompute codes.
- Recovery codes are stored **hashed**, shown once.
- Disabling needs password + a valid second factor. Nothing is deleted (non-negotiable 6).
- No admin reset in this iteration. See "Out of scope".

## Stage 1. Where it plugs in

`SecondFactorProvider` (`generateChallenge(userId, email, firstNames)` / `verify(userId, code)`) has exactly one implementation, and two classes inject it by that type: `AuthService` and `RedisEphemeralTokenService` (the `users/ → auth/` boundary that `UserService.deactivate` and the Git unlink use through `verifySecondFactor`). Adding a second implementation makes both injections ambiguous.

Solution, so that **neither caller changes**:

| Class | Role |
|---|---|
| `EmailOtpProvider` | Unchanged. |
| `TotpProvider` | New. `generateChallenge` does nothing (the code is already on the phone). `verify` checks the TOTP code. |
| `SecondFactorRouter` | New, `@Primary`, implements `SecondFactorProvider`. Both methods receive `userId`, so it picks per call: ACTIVE TOTP → `TotpProvider`, otherwise `EmailOtpProvider`. |

`EmailOtpProvider` and `TotpProvider` are injected into the router by concrete type. Nothing else injects them.

`SecondFactorRouter.verify(userId, code)` for a user with ACTIVE TOTP:

- `code` matches `\d{6}` → TOTP check;
- otherwise → recovery-code check.

Any place that verifies a second factor therefore accepts a recovery code for a TOTP user. That is intended: a user who lost the phone can still complete a step-up (for example the admin deactivation) with a recovery code.

Existing test doubles are not providers (`TestOtpSpy` extends `NotificationEventPublisher`), so they keep working. Confirm that by running the suite before writing code.

## Stage 2. Data

One migration, two tables. **No column is added to `users` or `users_audit`**, so the audit listener is not involved. This supersedes the line in `SPEC-users-service.md` (~§ "two_factor_secret as a field of User"): there is still no secret on `User`; it lives in its own table.

`user_totp`:

| Column | Type | Notes |
|---|---|---|
| `id` | same id type as other tables | |
| `user_id` | same type as `users.id` | FK to `users` |
| `secret_ciphertext` | `VARBINARY(64) NOT NULL` | AES-GCM output including the 16-byte tag |
| `nonce` | `VARBINARY(12) NOT NULL` | random per encryption |
| `key_version` | `TINYINT NOT NULL DEFAULT 1` | lets a future key rotation tell which key encrypted the row |
| `status` | `VARCHAR(16) NOT NULL` | `PENDING` or `ACTIVE` |
| `last_used_step` | `BIGINT NOT NULL DEFAULT 0` | last accepted 30 s window number |
| `created_at` | `TIMESTAMP NOT NULL` | |
| `confirmed_at` | `TIMESTAMP NULL` | set when it becomes ACTIVE |
| `disabled_at` | `TIMESTAMP NULL` | logical delete |
| `active_user_id` | generated | `IF(disabled_at IS NULL, user_id, NULL)` STORED, **unique** |

At most one non-disabled row per user, enforced by the unique generated column (same pattern as `active_secondary_email`).

`user_recovery_code`:

| Column | Type | Notes |
|---|---|---|
| `id` | | |
| `user_id` | | FK to `users` |
| `code_hash` | `CHAR(64) NOT NULL` | hex HMAC-SHA256, see Stage 4 |
| `created_at` | `TIMESTAMP NOT NULL` | |
| `used_at` | `TIMESTAMP NULL` | set when consumed **or retired** |

Unique `(user_id, code_hash)`. Regenerating or disabling sets `used_at` on the unused rows; it never deletes them.

## Stage 3. Crypto pieces

All in `auth/twofactor/`, no new dependency (`javax.crypto` and `SecureRandom`).

**`TotpGenerator`** (pure, no Spring):

- `generateSecret()`: 20 bytes from `SecureRandom`.
- `base32(byte[])`: RFC 4648, no padding, uppercase.
- `code(byte[] secret, long step)`: HOTP truncation per RFC 4226, 6 digits, zero-padded.
- `step(Instant)`: `epochSeconds / 30`.
- `match(byte[] secret, String code, Instant now, int windowSteps)`: returns the matching step, if any, among `step-window … step+window`. Compare with `MessageDigest.isEqual`, not `String.equals`. Do not short-circuit across the window; check every step so timing does not reveal which one matched.
- `otpauthUri(issuer, account, secretBase32)`: `otpauth://totp/{issuer}:{account}?secret=…&issuer={issuer}&algorithm=SHA1&digits=6&period=30`, with issuer and account percent-encoded.

Take `Instant` or an injectable `java.time.Clock` (add the bean only if the repo has none) so tests control time.

**`SecretCipher`**:

- AES-256-GCM, 12-byte random nonce per call, 128-bit tag.
- AAD = the `user_id` bytes, so a ciphertext copied to another user's row fails to decrypt.
- Key: `users.totp.encryption-key`, base64 of exactly 32 bytes, read from the env var `TOTP_ENCRYPTION_KEY`. If missing, not base64, or not 32 bytes, **the application refuses to start** (same posture as the RS256 keys). The error names the property, never the value.
- `encrypt(userId, secret) → (ciphertext, nonce, keyVersion)` and `decrypt(userId, ciphertext, nonce, keyVersion) → secret`.
- A failed decryption (tampered row, wrong key) throws an internal error. It is a 500, logged without the data. It must never be turned into `invalid-code`, or a wrong key would look like every user mistyping.

`scripts/gen-dev-keys.sh`: also generate a dev key (`openssl rand -base64 32`) into `secrets/`, with the same "do not overwrite" behaviour, and print the export line. The existing early `exit 0` when the RSA key exists must not skip this: handle both files independently.

Tests get a fixed key in `src/test/resources/application-test.properties`.

## Stage 4. Services

**`TotpService`** (`auth/services/`), `@Transactional` where it writes:

`isActive(userId)`: true when a non-disabled `ACTIVE` row exists.

`setup(userId, password)`:

- ACTIVE exists → `ApiException` `totp-already-active` (409).
- **The password is required on top of the session.** With a stolen session alone an attacker could enrol their own app, keep the recovery codes and lock the owner out, because disabling needs a valid code. Wrong password → `invalid-password` (400, see below). `confirm` needs no password: only whoever went through `setup` has seen the secret.
- PENDING exists → replace its secret, nonce and `last_used_step = 0` in place.
- None → insert PENDING.
- Two setups of one account can race, on the insert (unique key) or on the update of the pending row (optimistic lock). The loser gets `totp-setup-conflict` (409), never a server error. The same holds for `confirm` and `disable`, which write the row with `saveAndFlush` inside the method, so a lock failure surfaces there as the same 409 (and before any recovery code is issued or retired) and not at commit as a 500. Two tabs, or a double submit, end in a conflict the person can retry.
- Returns the Base32 secret and the `otpauth://` URI. The account label is the account email. This is the **only** time the secret leaves the server.
- Rows are stamped with the injected `Clock` (the factories take the instant), not with `Instant.now()`.

`confirm(userId, code)`:

- No PENDING row → `totp-setup-required` (409).
- Rate limit (below), then `match`. No match → `invalid-code` (400), nothing written.
- On match: one transaction does the replay guard (below), sets `status = ACTIVE`, `confirmed_at`, and generates the recovery codes. Returns them in clear, once.
- Then the controller closes **every other session** of the account (`SessionManagementService.closeOthers`: sessions deleted, refresh families revoked, security e-mail sent) and keeps the one that confirmed. Someone who turns TOTP on because they suspect the account may have a stolen refresh token out there, and gating only new logins would leave it working. A confirm that fails closes nothing.

`disable(userId, password, code)`:

- Not ACTIVE → `totp-not-active` (409).
- Password: `credentials.verifyPasswordOf(userId, password)` (`CredentialService`, already the `auth/ → users/` boundary). Wrong → `invalid-password` (400), not a 401: a 401 sends the person to the login screen and this is not about the session.
- Second factor: same check as login (TOTP or recovery code), through the router path.
- Order matters as in `UserService.deactivate`: do **every rejectable check first** and consume the second factor **last**, so a code is not burned by a request that then fails. The password check goes before the code.
- Then: `disabled_at = now`, retire all unused recovery codes. Sessions are **not** closed.

`regenerateRecoveryCodes(userId, code)`: ACTIVE required (`totp-not-active`); verify the code (TOTP only, a recovery code cannot mint more recovery codes); retire the unused codes; generate a new set; return it once.

`status(userId)`: `{ enabled, pending, recovery_codes_remaining }`.

**Replay guard.** A TOTP code is accepted at most once. After `match` returns step `s`:

```sql
UPDATE user_totp SET last_used_step = :s
WHERE id = :id AND status = 'ACTIVE' AND disabled_at IS NULL AND last_used_step < :s
```

One affected row → accepted. Zero rows → treat exactly as a wrong code (`invalid-code`).

**A replay does not count toward the lockout.** Before the lockout counts the attempt, a six-digit code that matches a step at or below `last_used_step` is refused with `invalid-code` and nothing is counted. The person who logs in with a code and, a moment later, confirms a step-up with the same one did nothing wrong, and five of those must not lock them out. The answer is the one a wrong code gets, so nothing is told about which codes were used. A wrong code still counts, and the update above stays the authority when two requests race with the same fresh code. The replay check itself passes a third counter first, `totp-replay`, with its own and looser limits (`users.ratelimit.replay-max-attempts` and `replay-window`, default 20 per `PT15M`): it decrypts the secret and computes HMACs, so it needs a bound, and a success clears it. Past that bound the answer is `too-many-attempts`. It does not close the difference between a replay (`invalid-code`) and a wrong code (`too-many-attempts`) while the login counter is locked; a code that was already used is of no use to whoever guesses it, so that is accepted. That makes the second of two concurrent requests with the same code fail. Do it as a single `@Modifying` query, not read-then-write. During `confirm` the same update applies to the PENDING row, so the code that confirmed enrolment cannot be replayed at the next login inside the same 30 s window (the user waits for the next code; mention it in the OpenAPI text).

**Recovery codes:**

- 10 codes per set; each 10 characters from `23456789ABCDEFGHJKMNPQRSTUVWXYZ` (no `I L O 0 1`), shown as `XXXXX-XXXXX`. About 49 bits each.
- Input is normalised before use: trim, uppercase, remove `-` and whitespace. The request validation accepts what normalisation accepts: the code is trimmed first (so a trailing line break is fine) and the two halves may be joined by a hyphen, a space or nothing.
- The code lives in `RecoveryCodeService` (`issue`, `accept`, `retireUnused`, `remaining`), apart from `TotpService`. The two lockout counters are named in `TotpThrottle.Bucket`, so a check cannot count in or clear the wrong one.
- Stored as hex `HMAC-SHA256(subkey, normalisedCode)`, where `subkey = HMAC-SHA256(encryptionKey, "recovery-code-v1")`. It is keyed on purpose: 49 bits is brute-forceable offline against a plain hash if the database leaks, but not without the key.
- Consume with an atomic `UPDATE … SET used_at = now WHERE user_id = :u AND code_hash = :h AND used_at IS NULL`; one row → valid. No read-then-write.

**Rate limiting.** There is no stored code with an attempts counter here (the OTP engine's budget does not apply), so use the existing progressive lockout:

- **Two buckets, not one** (plus the replay counter described above). `totp-login` covers the checks that need no session (`/2fa/verify` and the step-ups through `EphemeralTokenService`); `totp-manage` covers the signed-in operations (`setup`, `confirm`, `disable`, `regenerate`). Whoever only knows the password can spend the first one, and that must not stop the owner from managing their enrolment. (The login bucket can still lock the owner's *login*, as any lockout does.)
- Before every TOTP or recovery verification: `tokens.checkRateLimit(<bucket>, userId.toString(), <window>, <max>, true)`, with `rate.loginWindow()` and `rate.loginMaxFailures()` for `totp-login` and `rate.manageWindow()` and `rate.manageMaxFailures()` for `totp-manage`. If it returns a duration → `ApiException.tooManyAttempts(remaining)` (429).
- On success: `tokens.clearRateLimit(<bucket>, userId.toString())`. `setup` is the exception: it counts as an attempt and does not clear `totp-manage`, so repeating it cannot reset the count of `confirm`; `confirm`, `disable` and `regenerate` clear it when they succeed.
- Read the `checkRateLimit` / `clearRateLimit` contract in `TokenStore` before relying on this: `login()` uses the same shape and is the model.
- `totp-login` reuses the login window/max values. `totp-manage` has its own `users.ratelimit.manage-max-failures` and `users.ratelimit.manage-window` (default 5 and `PT15M`, the login's), so that the two buckets can be tuned without touching each other.

## Stage 5. Login changes (`AuthService`, DTOs)

`LoginResponse` gets one new field, `second_factor` (`@JsonProperty`), enum `SecondFactorMethod { EMAIL, TOTP }`. The existing fields and their names do not change.

`AuthService.login`, after credentials and the pending-account guard are unchanged:

- `totp.isActive(userId)` false → exactly today's behaviour, with `second_factor: EMAIL`.
- True → create the challenge in Redis as today, call `secondFactor.generateChallenge(...)` (the router sends it to `TotpProvider`, which does nothing), and answer `second_factor: TOTP`, `masked_email: null`, `channel: null`, `alternate_available: false`, `message` (Spanish, user-facing): `Ingresá el código de tu app de autenticación.`
- The `2fa` issued-challenges budget still applies. It bounds challenge creation, which is still worth bounding.

`AuthService.sendAlternateCode` (`POST /auth/2fa/alternate`): if the challenge's user has ACTIVE TOTP, answer `ApiException.invalidCode()` and do not spend the `2fa` budget. Same answer as an unknown challenge, so it reveals nothing.

`VerifyTwoFactorRequest.code`: the `@Pattern` becomes `\d{6}|[A-Za-z0-9]{5}-?[A-Za-z0-9]{5}`. The DTO cannot know the user, so `SecondFactorRouter.verify` refuses, with `invalid-code` and **without touching the e-mail code**, anything that is not six digits for a user without TOTP: a recovery-code shaped typo must not spend one of the attempts of the real code. The router also exposes `begin(...)`, which starts the challenge and returns the factor it chose, so `AuthService.login` asks once and what it reports is what was started. Everything else about `/auth/2fa/verify` (cookies, `recordLogin`, history, `SessionResponse`) is untouched, and the failure for a wrong, replayed, expired or unknown code stays the same `invalid-code` (non-negotiable 5).

`loginWithGoogle` asks the second factor after the Google account is verified, like the password login does. See open question 1.

## Stage 6. Endpoints

New `TotpController` in `auth/controllers/`, `@RequestMapping("${app.api.private-path}/me/totp")`, principal via `@AuthenticationPrincipal GatewayPrincipal` like `SecondaryEmailController`. Every endpoint has full OpenAPI annotations (`OpenApiIT` is the contract).

| Method and path | Body | Success | Errors (`type`) |
|---|---|---|---|
| `GET /me/totp` | none | 200 `{enabled, pending, recovery_codes_remaining}` | |
| `POST /me/totp/setup` | `{password}` | 200 `{secret, otpauth_uri}` | `invalid-password` 400, `totp-already-active` 409, `totp-setup-conflict` 409, `too-many-attempts` 429 |
| `POST /me/totp/confirm` | `{code}` | 200 `{recovery_codes: [10 strings]}` | `totp-setup-required` 409, `invalid-code` 400, `too-many-attempts` 429 |
| `DELETE /me/totp` | `{password, code}` | 204 | `totp-not-active` 409, `invalid-password` 400, `invalid-code` 400, `too-many-attempts` 429 |
| `POST /me/totp/recovery-codes` | `{code}` (six digits) | 200 `{recovery_codes: [10 strings]}` | `totp-not-active` 409, `invalid-code` 400, `validation` 400, `too-many-attempts` 429 |

Notes:

- `DELETE` with a body has precedent here (the admin deactivation).
- `code` in `confirm` and `recovery-codes` validates as exactly 6 digits (a recovery code cannot mint recovery codes, so it is refused as `validation` before it counts as an attempt); `DELETE` also accepts the recovery-code format.
- A wrong password is **`invalid-password`, a 400, never a 401**: a 401 sends the person to the login screen (non-negotiable 3), and a frontend that treats it as an expired session would log them out in the middle of the flow.
- `users.totp.window-steps` is validated at start-up (0 to 2); a negative value would refuse every code and a wide one makes replay and guessing easier.
- Responses that carry a secret or recovery codes set `Cache-Control: no-store`.
- Register the new `type` values wherever `ErrorTypes` lives, and make sure 404/405/validation for the new paths still come out as `problem+json` (`OpenApiIT`, error-contract tests).
- The gateway is the only way in. No new route is needed in this service; if the gateway has an allowlist for `/me/*`, say so in the PR so the owner of that repo can add the path.

## Logging and secrets

Never log the secret, the `otpauth` URI, a TOTP code, a recovery code, or the encryption key, including in exception messages and in `toString()` of any record that holds them (override or avoid records with these fields for log-reachable types). One log line per request keeps carrying `requestId` and `traceId` only.

## Out of scope

- **Admin reset of someone's TOTP.** A user who loses the phone and every recovery code stays locked out. Document the manual fix in `docs/runbooks/` (set `disabled_at` on the row, retire the recovery codes) and leave the feature for a follow-up.
- Mandatory TOTP for ADMIN or GESTOR.
- Notification emails on enable/disable/recovery-code use. Any new `EmailType` is a change to the Kafka notification contract owned by another team; do not add one.
- New outbox events or topics. Nothing here is published.
- SMS, push, WebAuthn. (Trusted devices were out of scope here; they are now covered by `DEC-56`, see `docs/SPEC-trusted-devices.md`. The TOTP challenge and recovery codes work the same way; a trusted device only skips the code of `/login`.)
- Key rotation tooling. `key_version` exists only so it can be added later.

## Open questions (do not decide silently)

1. **DECIDED, changed: Google sign-in asks the second factor like the password does.** It used to skip it by an earlier product decision (`/auth/google`: "no code is sent"), so a TOTP user could enter with Google and never see TOTP. Now `loginWithGoogle` answers the same as `login`: a browser that presents the trusted-device cookie (DEC-56) of that account gets its session, any other one gets a challenge (`second_factor` `EMAIL` or `TOTP`) that `/2fa/verify` completes. The route answers a challenge instead of a session, and the frontend opens the code screen for it. `GoogleLoginIT` pins it. Decided on 2026-11-02; the approval of this change and of 2026-P4-FE/2026-PIV-TPI-FE#2037 is the team's confirmation. Considered and discarded: keeping Google without the factor (it stays easier than the password, and the platform cannot know whether the Google account has its own verification) and asking a code on every Google sign-in (extra friction on a trusted device, where the password login does not ask either). Rollout: the frontend goes out first, because it understands both answers (session or challenge); the backend goes out after it, because the previous frontend cannot read a challenge and would take it for a session.
2. **Issuer name** shown inside the authenticator app. Property `users.totp.issuer`, default `UTN FRC TUP`. Confirm the product name.
3. **Window size.** `users.totp.window-steps`, default `1` (current step ± 1). Keep unless a clock-drift test says otherwise.

## Audit trail

Turning the second factor on or off and replacing the recovery codes are written to the audit
topic (`identity.audit.events`) in the same transaction as the change:

| Action | Event |
|---|---|
| `confirm`, first code accepted | `TOTP_ENABLED` |
| `disable` | `TOTP_DISABLED` |
| `regenerateRecoveryCodes` | `TOTP_RECOVERY_CODES_REGENERATED` |

The payload is `user_id` and `occurred_at`: never a secret, a code or a recovery code. `setup`
and rejected requests publish nothing, and nobody is notified by mail. `user_totp` is deliberately
not an `@AuditedTable` (its ciphertext would be copied into a history table), so these events are
the only trace of the enrolment. Contracts: `KAFKA-EVENT-CONTRACTS.md`. Tests: `LoginTotpIT` (event
and exact field set, nothing written by `setup` or by a rejected confirm) and
`TotpServiceThrottleTest`.

## Tests

Unit (no Spring):

- `TotpGeneratorTest`: the RFC 6238 SHA-1 test vectors (secret `12345678901234567890`, times 59, 1111111109, 1111111111, 1234567890, 2000000000, 20000000000, truncated to 6 digits); window ±1 accepted and ±2 rejected; Base32 round trip; `otpauth` URI encoding of an issuer or account with spaces and `@`.
- `SecretCipherTest`: round trip; same plaintext gives different ciphertext and nonce; flipped ciphertext bit fails; wrong key fails; ciphertext from user A fails for user B (AAD); startup fails for missing, non-base64 and wrong-length keys.
- `RecoveryCodeTest`: alphabet and format, normalisation (`abcde-fghjk`, with spaces, lowercase), HMAC differs from the plain SHA-256, same code same hash.

Integration (`*IT`, Testcontainers like the rest). Obtain the secret from the setup response and compute codes with `TotpGenerator` and a controlled clock; no spy needed.

- `TotpEnrollmentIT`: setup → PENDING; second setup replaces the secret; confirm with a wrong code writes nothing; confirm with a good code → ACTIVE and 10 recovery codes; setup when ACTIVE → 409; confirm with no PENDING → 409; the response has `Cache-Control: no-store`.
- `LoginTotpIT`: a user without TOTP logs in exactly as before (`second_factor: EMAIL`, email queued); a TOTP user gets `second_factor: TOTP`, **no row in `outbox_events`** for the code, and `/2fa/verify` with the app code returns the cookies; the same code twice → second is `invalid-code`; the code that confirmed enrolment is rejected at login inside its own window; ±1 step accepted, ±2 rejected; wrong code response is identical to an unknown challenge's; repeated failures → 429; `/2fa/alternate` for a TOTP challenge → `invalid-code`; two concurrent verifications with the same code → exactly one succeeds.
- `RecoveryCodeIT`: a recovery code logs in once and not twice; format variants accepted; regenerating invalidates the previous set; a recovery code cannot regenerate codes.
- `TotpDisableIT`: wrong password → `invalid-password` (400), TOTP still ACTIVE, code **not** consumed; good password + wrong code → 400; good both → 204, `disabled_at` set, the row still exists, unused recovery codes retired, next login is back to email; a fresh setup afterwards works and produces a different secret; sessions stay open.
- `TotpStepUpIT`: with TOTP active, `DELETE /api/users/{id}` (admin deactivation) and the Git unlink succeed with the app code instead of the email code, with no change to those controllers.
- `TotpLoggingTest`: a request that carries a secret or code leaves none of them in the log output.
- Existing suites: `LoginIT`, `AccountStateLoginIT`, `AdminRulesIT` and `SessionManagementIT` pass unmodified. `GoogleLoginIT` was updated for the second factor of Google sign-in (open question 1). `ArchitectureTest`, `SnakeCaseContractTest` and `OpenApiIT` pass.

## Definition of done

- `mvn verify` green, run in full.
- App starts with the generated dev key and refuses to start without it.
- Swagger shows the new endpoints and the new `second_factor` field.
- `docs/runbooks/` has the lockout recovery note; `AGENTS.md` "Getting started" mentions the new env var next to the RS256 keys.
- The PR description lists the three open questions.

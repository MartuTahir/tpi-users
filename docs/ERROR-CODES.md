# Users-service error codes

Every error tpi-users answers carries a stable **`code`**. Clients switch on
`code` and pick their own (translated) text from it; `title` and `detail` are
for humans reading logs and must never be parsed. **`code` is the source of
truth**; `type` and `status` are kept unchanged for compatibility.

The constant name is the wire value (`UsersErrorCode` in
`shared/web/UsersErrorCode.java`): a code is never renamed or reused. A code
that stops being emitted is marked `@Deprecated`, not removed.

- Gateway counterpart: [`docs/ERROR-CODES.md` in tpi-api-gateway](https://github.com/2026-P4-BE/tpi-api-gateway/blob/develop/docs/ERROR-CODES.md)
  (the link works once PR #63 of the gateway is merged).
- How the frontend should consume this catalog: [FRONTEND-ERROR-GUIDE.md](FRONTEND-ERROR-GUIDE.md).
- This file is checked by `ErrorCodeCatalogTest`: every constant of
  `UsersErrorCode` must appear exactly once in the family tables below, with
  its default HTTP status and its `type` slug, and the tables cannot list a code
  that no longer exists. Edit the tables when you add, remove or change a code.

## Body

Every error is `application/problem+json` (RFC 9457) plus four contract keys (`code`, `params`, `errors`, `timestamp`).
A real body (from `GlobalExceptionHandlerTest`, a gated account):

```json
{
  "type": "https://tpi.utn.frc/errors/pending-account",
  "title": "Account pending validation",
  "status": 403,
  "detail": "The account is not active.",
  "instance": "/api/users/me",
  "request_id": "req-1",
  "account_status": "PENDING_COURSE",
  "code": "USERS_PENDING_ACCOUNT",
  "params": { "accountStatus": "PENDING_COURSE" },
  "errors": [],
  "timestamp": "2026-10-12T15:04:05Z"
}
```

| Key | Always | Notes |
|---|---|---|
| `type` | yes | `https://tpi.utn.frc/errors/<slug>`. Compatibility only: several codes share a slug (see below). |
| `title`, `detail` | yes | For humans and logs. Never parse them. `detail` of a validation error may name the field. |
| `status` | yes | The HTTP status, repeated in the body. |
| `instance` | yes | The request path. |
| `request_id` | no | Echo of the `X-Request-Id` request header, when it came. Quote it when reporting a problem. |
| `code` | yes | One of the codes below. |
| `params` | yes | Named values for the client's message, keys in camelCase; `{}` when there are none. Never carries the value the caller sent or internal data. |
| `errors` | yes | `[]` unless the request failed field validation (see below). |
| `timestamp` | yes | ISO-8601 UTC, truncated to seconds. |
| root extras | no | Legacy snake_case copies of some params (`account_status`, `current_role`, `retry_after_seconds`, ...). See the next section. |

Headers: `Retry-After` (whole seconds) on `USERS_TOO_MANY_ATTEMPTS` and
`USERS_ASSET_BUSY`; `Allow` on `METHOD_NOT_ALLOWED`.

### `errors[]` (field validation)

A field-level failure is a `400` whose top-level `code` is `VALIDATION_ERROR`
and whose `errors[]` has one item per invalid field. Each item is
`{ "field", "code", "params" }`:

- `field`: the wire name of the field (the name in the JSON body, snake_case when
  the API says so, for instance `full_name` or `password_confirmation`); a
  dotted path with indexes for nested ones; `null` when the failure has no
  field (an unreadable body).
- `code`: one of the *Validation field codes* below.
- `params`: named values of that failure (`min`, `max`, `unit`, `allowed`). The
  value the caller sent is never included.

A body of this shape (the two fields come from the `Signup` record of
`GlobalExceptionHandlerTest`; `detail` and `instance` are illustrative):

```json
{
  "type": "https://tpi.utn.frc/errors/validation",
  "title": "Invalid request",
  "status": 400,
  "detail": "full_name: must not be blank; secret: size must be between 5 and 2147483647",
  "instance": "/api/users/public/example",
  "code": "VALIDATION_ERROR",
  "params": {},
  "errors": [
    { "field": "full_name", "code": "VALIDATION_REQUIRED", "params": {} },
    { "field": "secret", "code": "VALIDATION_TOO_SHORT", "params": { "min": 5, "unit": "characters" } }
  ],
  "timestamp": "2026-10-12T15:04:05Z"
}
```

A business-rule `400` (for instance `USERS_INVALID_PASSWORD`) keeps `errors: []`.

## `params` key style (decision)

- Keys **inside `params`** are camelCase (`retryAfterSeconds`, `accountStatus`).
- **Top-level** keys are snake_case (`request_id`, `account_status`).
- It is the same in users-service and in the gateway.

`ApiException#with(key, value)` is how the legacy root extras are written: it
puts `key` (snake_case) at the root **and** mirrors it into `params` converted
to camelCase. `ApiException#param(name, value)` writes only into `params`.
The codes that also carry a root extra are:

| `code` | Root extra (snake_case) | Mirrored in `params` as |
|---|---|---|
| `USERS_PENDING_ACCOUNT` | `account_status` | `accountStatus` |
| `USERS_ALREADY_REGISTERED_OTHER_ROLE` | `current_role` | `currentRole` |
| `USERS_TOO_MANY_ATTEMPTS` | `retry_after_seconds` | `retryAfterSeconds` |
| `USERS_ASSET_BUSY` | `retry_after_seconds` | `retryAfterSeconds` |
| `USERS_GITHUB_EMAIL_MISMATCH` | `provider`, `provider_username`, `provider_email`, `account_email` | `provider`, `providerUsername`, `providerEmail`, `accountEmail` |
| `USERS_TERMS_COOLDOWN_NOT_ELAPSED` | `next_allowed_date` | `nextAllowedDate` |
| `USERS_TERMS_VERSION_CODE_REGRESSIVE` | `active_version_code` | `activeVersionCode` |

Every other code puts its values only in `params` (or has none). New clients
must read `params`; the root copies exist for old readers and may be removed
later.

### Known exceptions to the style

Found while reading the code. None is changed by this document.

1. **Some values travel twice.** A root extra and its `params` mirror hold the
   same value (`account_status` and `params.accountStatus`). Prefer `params`.
   The frontend's case-converter interceptor turns root keys into camelCase on
   arrival, so after it runs the same value is also at `body.accountStatus`.
2. **`errors[].field` values are not param keys and can be snake_case**
   (`full_name`, `password_confirmation`, `github_username`). They are wire
   names of request fields; the case converter does not touch values, so
   a form that uses camelCase control names must convert them
   (see the frontend guide).
3. **`recovery_reference` is not in any error body.** It is the snake_case key of
   the audit rows and of the Kafka payload of the admin emergency recovery
   events (`ADMIN_MFA_EMERGENCY_ISSUED` / `_USED`), and the notification
   variables of the same flow use `recoveryReference`. Nothing in `params`
   or at the root of a problem body carries it.
4. **The type of a uniqueness-violation answer is always `duplicate-email`.**
   `DataIntegrityViolationException` is answered with `code` `USERS_DUPLICATE_EMAIL`,
   `USERS_DUPLICATE_LEGAJO` or `CONFLICT` depending on the violated index, but
   the handler sets the `type` to `duplicate-email` in every case. Switch on `code`.
5. **`request_id` is validated in one path only.** The exception handler echoes
   the `X-Request-Id` header as received; the writer used by the security chain
   and the body-size filter (401, 403, 413 before the controller) echoes it only
   when it matches `[A-Za-z0-9._-]{1,64}`.
6. **No snake_case key was found inside `params`** in any code path (handler,
   `ApiException`, `ValidationErrors`, `MediaRejection`, the filters).

## Codes

Columns: `code` | HTTP status | `type` slug (`https://tpi.utn.frc/errors/<slug>`) |
`params` (key, JSON type) | when it happens | what the frontend should do.
The HTTP status and the slug are the defaults of the constant (`UsersErrorCode`);
the notes below the tables list the few cases that deviate.

<!-- catalog:begin -->

### Generic (HTTP plumbing) (12)

Produced by the exception handler and the security chain for anything that is not a business rule. They share their name and status with the gateway (see the shared section).

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `VALIDATION_ERROR` | 400 | `validation` | — (the detail is in `errors[]`) | Bean Validation, an unreadable body, a bad parameter, any input rule. Also any unmapped 4xx raised as a Spring `ErrorResponse` (it keeps its own status). | Show `errors[]` per form field (see the frontend guide); without items, show a generic invalid-request message. |
| `NOT_ACCEPTABLE` | 406 | `not-acceptable` | — | The `Accept` header cannot be satisfied. | Client bug: log it, show the generic message. |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | `unsupported-media-type` | — | The request `Content-Type` is not supported. | Client bug: log it, show the generic message. |
| `PAYLOAD_TOO_LARGE` | 413 | `validation` | `max` (number, bytes) | The request body exceeds the configured cap (a filter answers before the controller). | Tell the user the payload is too big (use `max`). |
| `METHOD_NOT_ALLOWED` | 405 | `route-not-found` | `method` (string, the verb sent) | The verb is not supported on the route. The `Allow` header lists the supported ones. | Client bug: log it, show the generic message. |
| `ROUTE_NOT_FOUND` | 404 | `route-not-found` | — | The route does not exist, or the resource behind a lookup route is not there (e.g. mini profile). Never a 401. | Show a not-found state; never log the user out. |
| `UNAUTHENTICATED` | 401 | `not-authenticated` | — | No validated identity: the security chain or an unauthenticated caller. | Close the local session and go to login (same branch as `USERS_SESSION_CLOSED`). |
| `FORBIDDEN` | 403 | `access-denied` | — | The caller is known but not allowed to do this. | Show the no-permission message; do not log out. |
| `ORGANIZATION_MISMATCH` | 403 | `organization-mismatch` | — | The `organization_id` query parameter differs from the signed organization forwarded by the gateway. | Do not log out: refresh the organization context and retry with the current one. |
| `ORGANIZATION_REQUIRED` | 403 | `organization-required` | — | A service call to a tenant route carries no signed organization context. | Do not log out: the caller must use a service token with `org_id`. |
| `CONFLICT` | 409 | `conflict` | — | A write conflicts with existing data that is not an e-mail or a legajo (a setting changed concurrently, or a uniqueness violation on an unknown index). | Ask the user to reload and retry. |
| `INTERNAL_ERROR` | 500 | `internal-error` | — | Unexpected failure (any other 5xx). The body carries no internal detail. | Show the generic error; offer to retry; log `request_id`. |
| `SERVICE_UNAVAILABLE` | 503 | `service-unavailable` | `dependency` (string; only on the variants below) | A dependency did not answer. Variants by `type`: `service-unavailable` (default, no params), `storage-unavailable` (`dependency: storage`), `course-unavailable` (`dependency: courses`), `google-unavailable` (`dependency: google`). Users sends no `Retry-After` here; the gateway adds one when its circuit breaker answers. | Retry once after a short wait (honor `Retry-After` / `retryAfterSeconds` when present), then show the unavailable message. |
| `BAD_GATEWAY` | 502 | `bad-gateway` | `dependency` (string) | A dependency answered something unusable. The only emitter today is `type: provider-unavailable`, with `dependency` = `github` or `bitbucket` (lower case). | Show the provider-unavailable message; offer to retry later. |

Status passthrough: a Spring `ErrorResponse` with a status that has no dedicated
code is answered with its own status and the code of its class, that is,
`VALIDATION_ERROR` for any other 4xx (`type` `validation`) and `INTERNAL_ERROR`
for any other 5xx.

### Ephemeral notes (1)

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_NOTES_UNAVAILABLE` | 503 | `notes-unavailable` | — | Ephemeral storage or its rate limiter is unavailable. | Preserve the draft, show a localized Notes error by type, and offer an explicit retry. |

### Session & account (17)

Authentication, the account gates (three of the 403 gates are also emitted by the gateway) and account-state rules.

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_INVALID_CREDENTIALS` | 401 | `invalid-credentials` | — | Wrong username or password. One answer for "no such e-mail" and "wrong password" (anti-enumeration). | Show the login error inline; never reveal which part was wrong. |
| `USERS_SESSION_CLOSED` | 401 | `session-closed` | — | The session is no longer active (logout, refresh-token reuse, revoked family). Also emitted by the gateway. | Clear the local session and go to login. |
| `USERS_SESSION_SUPERSEDED` | 401 | `session-superseded` | — | Legacy single-session contract (another device signed in). Defined and deprecated: no endpoint emits it today. | Keep the branch (same as session closed) until the code is removed. |
| `USERS_PENDING_ACCOUNT` | 403 | `pending-account` | `accountStatus` (string: `PENDING_EMAIL`, `PENDING_COURSE`, `ACTIVE`, `DEACTIVATED`); root copy `account_status` | The account is not active. Also emitted by the gateway (`AccountStateGuard`). | Go to the account-pending screen; use `accountStatus` to pick its text. |
| `USERS_ACCOUNT_SUSPENDED` | 403 | `account-suspended` | — | A platform operator suspended the account. Login (after the password checks out), Google login, second factor (emergency codes included) and alternate codes refuse it, and the fine gate answers it instead of `pending-account`. A suspension deletes the account's sessions, so refresh normally answers `session-closed` and only answers this in a race. `GET /me` skips the gate and reports `account_status: SUSPENDED`. A reactivation lifts it. | Clear the session and go to the login screen with a suspension notice; never the account-pending screen. |
| `USERS_PASSWORD_CHANGE_REQUIRED` | 403 | `password-change-required` | — | The password must be changed before anything else. Also emitted by the gateway. | Go to the change-password screen. |
| `USERS_ONBOARDING_PENDING` | 403 | `onboarding-pending` | — | The onboarding is not complete. Also emitted by the gateway. | Go to the onboarding screen. |
| `USERS_LAST_ADMIN` | 409 | `last-admin` | — | The operation would leave the platform without an ADMIN. | Show the inline message; the action is not possible. |
| `USERS_INVALID_TRANSITION` | 409 | `invalid-transition` | `from`, `to` (string, account statuses) | The account-state change is not allowed from the current state. | Show the inline message and refresh the account. |
| `USERS_USER_NOT_FOUND` | 404 | `user-not-found` | — | No such user. | Show a not-found state. |
| `USERS_CANNOT_DEACTIVATE_SELF` | 400 | `validation` | `role` (string, the caller's role) | A GESTOR or ADMIN tried to deactivate their own account. | Disable or explain the action; no retry. |
| `USERS_CANNOT_CHANGE_OWN_ROLE` | 400 | `validation` | `role` (string, the caller's role) | A GESTOR tried to change their own role. | Disable or explain the action; no retry. |
| `USERS_CANNOT_CLOSE_CURRENT_SESSION` | 400 | `validation` | — | The caller tried to close, from the session list, the session they are using. | Explain that logout is the way to close the current session. |
| `USERS_ONBOARDING_TOUR_INCOMPLETE` | 400 | `validation` | — | Onboarding cannot close before the guided tour is completed. | Send the user back to the tour. |
| `USERS_INVALID_CODE` | 400 | `invalid-code` | — | The one-time code is wrong or expired (one answer for both). | Show the inline message; offer to ask for a new code. |
| `USERS_INVALID_LINK` | 400 | `invalid-link` | — | The single-use link is invalid or expired (one answer for both). | Show the invalid-link message; offer to restart the flow. |
| `USERS_TOO_MANY_ATTEMPTS` | 429 | `too-many-attempts` | `retryAfterSeconds` (number, whole seconds, minimum 1); root copy `retry_after_seconds`; header `Retry-After` (same number) | Locked out by attempts: login, 2FA, password reset, activation, invitation redeem, secondary e-mail, Google link, TOTP. The gateway's own rate limit uses another code (`GATEWAY_RATE_LIMITED`). | Show a countdown from `retryAfterSeconds` and disable the form until it ends. |
| `USERS_INVALID_PASSWORD` | 400 | `invalid-password` | — | The password that confirms a sensitive action (for instance in the authenticator app) is wrong. It is a 400 on purpose: a 401 would close the session. | Show the inline error on the password field; never log out. |

### Registration & whitelist (10)

Sign-up, the e-mail whitelist and duplicates.

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_WHITELIST_REQUEST_EXPIRED` | 400 | `whitelist-request-expired` | — | A whitelist request is past its deadline. | Show the expired message; the person has to ask again. |
| `USERS_EMAIL_NOT_WHITELISTED` | 403 | `email-not-whitelisted` | `allowedDomains` (string[], sorted; only when the domain list is known) | The e-mail is not institutional or not enabled. | Show the inline message; list `allowedDomains` when present. |
| `USERS_ENDPOINT_REMOVED` | 410 | `endpoint-removed` | — | Staff registration without an invitation was removed. | The client is outdated: route the user to the invitation flow. |
| `USERS_DUPLICATE_EMAIL` | 409 | `duplicate-email` | — | An active account already has that e-mail. Also the answer to a uniqueness violation on an e-mail index. | Show the inline message on the e-mail field. |
| `USERS_ALREADY_REGISTERED` | 409 | `already-registered` | — | The e-mail is already registered with the requested role. | Show the inline message; offer login. |
| `USERS_ALREADY_REGISTERED_OTHER_ROLE` | 409 | `already-registered-other-role` | `currentRole` (string: `ADMIN`, `GESTOR`, `PROFESSOR`, `STUDENT`); root copy `current_role` | The e-mail is registered with another role. | Show the inline message with the current role. |
| `USERS_DUPLICATE_LEGAJO` | 409 | `duplicate-legajo` | — | The legajo is already used (also from a uniqueness violation on the legajo index). | Show the inline message on the legajo field. |
| `USERS_EMAIL_ALREADY_WHITELISTED` | 400 | `validation` | — | A concurrent approval whitelisted the e-mail while this request was being approved. | Refresh the request list. |
| `USERS_EMAIL_WHITELISTED_UNDER_OTHER_ROLE` | 400 | `validation` | — | The e-mail of the request is already whitelisted under another role. | Show the inline message; handle it from the whitelist. |
| `USERS_WHITELIST_REQUEST_ALREADY_RESOLVED` | 400 | `validation` | — | The whitelist request was already approved or rejected. | Refresh the request list. |

### Permissions & organization access (7)

Permission assignment and organization-administration rules.

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_PERMISSION_ESCALATION` | 403 | `permission-escalation` | — | A change would give an account a permission the actor does not hold. | Keep the change disabled and show the access-denied message. |
| `USERS_UNKNOWN_PERMISSION` | 422 | `unknown-permission` | — | A permission code is not present in the closed catalogue. The base pack edits (`/platform/base-packs/{key}/permissions/{code}`) answer it with 400, since the code is in the path. | Reload the catalogue and report a configuration mismatch. |
| `USERS_PERMISSION_WRONG_SCOPE` | 422 | `permission-wrong-scope` | — | A permission or pack belongs to a different account scope. | Do not retry the same assignment. |
| `USERS_LAST_ORG_ADMIN` | 409 | `last-org-admin` | — | An operation would leave an organization without an active administrator. | Keep the action disabled until another administrator is assigned. |
| `USERS_PERMISSION_CONFLICT` | 409 | `permission-conflict` | — | A permission change conflicts with the current pack or grant state. | Reload effective access and retry if the conflict is resolved. |
| `USERS_PERMISSION_PACK_NAME_TAKEN` | 409 | `permission-pack-name-taken` | — | Another live pack of the same scope, or a system pack it can see, already has that name. Case and accents do not count. | Ask for a different name. |
| `USERS_ORGANIZATION_NAME_TAKEN` | 409 | `organization-name-taken` | `name` | Another organization already has that name when one is created. Case and accents do not count. | Ask for a different name. |
| `USERS_ORGANIZATION_SLUG_TAKEN` | 409 | `organization-slug-taken` | `slug` | The slug already belongs to another organization when one is created. | Ask for a different slug. |

### Git provider linking (10)

Linking a GitHub or Bitbucket account to the user.

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_PROVIDER_NOT_SUPPORTED` | 400 | `provider-not-supported` | — | The git hosting provider is not available. | Show the inline message. |
| `USERS_INVALID_LINK_STATE` | 400 | `invalid-link-state` | — | The OAuth link state is invalid or expired. | Ask the user to start the link again. |
| `USERS_LINK_USER_MISMATCH` | 409 | `link-user-mismatch` | — | The authorization was started by another session. | Ask the user to start the link again. |
| `USERS_PROVIDER_ALREADY_LINKED` | 409 | `provider-already-linked` | `provider` (string: `GITHUB`, `BITBUCKET`) | The user already linked that provider. | Show the inline message. |
| `USERS_PROVIDER_ACCOUNT_TAKEN` | 409 | `provider-account-taken` | `provider` (string) | The provider account belongs to another user. | Show the inline message. |
| `USERS_PROVIDER_NOT_LINKED` | 404 | `provider-not-linked` | — | There is no active link with that provider. | Show the inline message. |
| `USERS_PROVIDER_INVALID_IDENTITY` | 502 | `provider-invalid-identity` | — | The provider returned an invalid identity. | Ask the user to retry later. |
| `USERS_GITHUB_EMAIL_UNAVAILABLE` | 502 | `github-email-unavailable` | `provider` (string, always `GITHUB`) | GitHub returned no verified primary e-mail. | Explain how to verify the e-mail at GitHub. |
| `USERS_GITHUB_EMAIL_PERMISSION_REQUIRED` | 502 | `github-email-permission-required` | `provider` (string, always `GITHUB`) | The GitHub e-mail permission was not granted. | Ask the user to grant it and retry. |
| `USERS_GITHUB_EMAIL_MISMATCH` | 409 | `github-email-mismatch` | `provider` (string), `providerUsername` (string), `providerEmail` (string, masked `r***@domain`), `accountEmail` (string, masked); root copies `provider`, `provider_username`, `provider_email`, `account_email` | The verified provider e-mail differs from the account e-mail. Both addresses arrive masked. Used for Bitbucket too, despite the name. | Show the masked addresses and tell the user to fix the e-mail at the provider. |

### Avatar, banner, logo & assets (13)

Uploads. The four `INVALID_*` codes carry the same media rejection params (see below the table).

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_INVALID_AVATAR` | 400 | `invalid-avatar` | media rejection params (below) | The avatar has a disallowed type, size or content. | Explain next to the photo using `reason`, `allowedTypes`, `max`. |
| `USERS_AVATAR_NOT_UPLOADED` | 400 | `avatar-not-uploaded` | — | No avatar object was uploaded for that key. | Upload again. |
| `USERS_AVATAR_CONFLICT` | 409 | `avatar-conflict` | — | Another avatar change was saved first. | Reload the profile and retry. |
| `USERS_INVALID_BANNER` | 400 | `invalid-banner` | media rejection params (below) | The banner has a disallowed type, size or content. | Explain next to the banner using `reason`, `allowedTypes`, `max`. |
| `USERS_BANNER_NOT_UPLOADED` | 404 | `banner-not-uploaded` | — | No banner object was uploaded for that key. | Upload again. |
| `USERS_BANNER_CONFLICT` | 409 | `banner-conflict` | — | Another banner change was saved first. | Reload the profile and retry. |
| `USERS_INVALID_LOGO` | 400 | `invalid-logo` | media rejection params (below) | The organization logo has a disallowed type, size (max 2 MiB) or content. | Explain next to the logo using `reason`, `allowedTypes`, `max`. |
| `USERS_LOGO_NOT_UPLOADED` | 400 | `logo-not-uploaded` | — | No logo object was uploaded for that key. | Upload again. |
| `USERS_INVALID_ASSET` | 400 | `invalid-asset` | media rejection params (below) | The asset has a disallowed type, size or content. | Explain using `reason`, `allowedTypes`, `max`. |
| `USERS_ASSET_NOT_UPLOADED` | 400 | `asset-not-uploaded` | — | No asset object was uploaded for that key. | Upload again. |
| `USERS_ASSET_NOT_FOUND` | 404 | `asset-not-found` | — | No asset exists for that hash. | Show a not-found state. |
| `USERS_ASSET_BUSY` | 429 | `asset-busy` | `retryAfterSeconds` (number; today always 2); root copy `retry_after_seconds`; header `Retry-After` | Asset processing is saturated; nothing was written. | Retry automatically after `retryAfterSeconds`. |
| `USERS_STORAGE_QUOTA_EXCEEDED` | 507 | `storage-quota-exceeded` | — | The asset storage is full. | Tell the user to free space or contact an admin. |

**Media rejection params** (`USERS_INVALID_AVATAR`, `USERS_INVALID_BANNER`, `USERS_INVALID_LOGO`, `USERS_INVALID_ASSET`),
present when the rejection has a reason; limits come from configuration, never from the caller's input:

| `reason` (string) | Other params |
|---|---|
| `CONTENT_TYPE_NOT_ALLOWED` | `allowedTypes` (string[], sorted) |
| `SIZE_OUT_OF_RANGE` | `max` (number, bytes; the accepted size is `1..max`) |
| `CONTENT_MISMATCH` | `allowedTypes` (string[], sorted) |

Some rejections (for instance a missing content type) have no params at all: treat `params` as optional.

### Invitations (3)

Redeeming a course or staff invitation.

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_INVALID_INVITATION` | 404 | `invalid-invitation` | — | The invitation is invalid, expired, used or revoked (one answer for all, anti-enumeration). | Show the message; ask for a new invitation. |
| `USERS_INVITATION_LOCKED` | 409 | `invitation-locked` | — | Too many wrong course codes burned the invitation. | Ask for a new invitation. |
| `USERS_INVITATION_NO_LONGER_VALID` | 409 | `invitation-no-longer-valid` | — | A platform invitation could not be completed as issued: whoever invited lost the authority to give its pack, or the pack no longer exists. Nothing was created. | Ask the person who invited for a new invitation. |

### Secondary e-mail (7)

The backup address and its verification.

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_SECONDARY_EMAIL_TAKEN` | 409 | `secondary-email-taken` | — | The backup address belongs to another account. | Show the inline message on the field. |
| `USERS_INSTITUTIONAL_EMAIL` | 400 | `institutional-email` | — | The backup or Google address is missing. Any domain is otherwise accepted. | Show the inline message on the field. |
| `USERS_SAME_AS_MAIN_EMAIL` | 400 | `same-as-main-email` | — | The backup address equals the account's main e-mail (case-insensitive). | Show the inline message on the field. |
| `USERS_SECONDARY_ALREADY_VERIFIED` | 409 | `secondary-already-verified` | — | The backup address is already verified. | Refresh the profile state. |
| `USERS_SECONDARY_NOT_FOUND` | 404 | `secondary-not-found` | — | The account has no backup address. | Refresh the profile state. |
| `USERS_PENDING_MISMATCH` | 400 | `pending-mismatch` | — | The e-mail is not the one waiting for the verification code. | Ask the user to use the pending address or start again. |
| `USERS_SECONDARY_NOT_VERIFIED` | 409 | `secondary-not-verified` | — | The backup address is not verified, so the action is refused. | Prompt to verify the address first. |
| `USERS_REPLACEMENT_REQUIRED` | 409 | `replacement-required` | — | Replacing the backup address needs an explicit confirmation that was not sent. | Show the replace confirmation and retry with it. |

### Google account (6)

Linking and signing in with Google.

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_GOOGLE_UNLINK_REQUIRED` | 409 | `google-unlink-required` | — | Saving the address unlinks Google and the user did not accept that. | Show the notice that asks first, then retry accepting it. |
| `USERS_GOOGLE_ALREADY_LINKED` | 409 | `google-already-linked` | — | The account already has Google linked. | Refresh the profile state. |
| `USERS_GOOGLE_SUBJECT_TAKEN` | 409 | `google-subject-taken` | — | The Google account belongs to another user. | Show the inline message. |
| `USERS_INVALID_GOOGLE_CREDENTIAL` | 400 | `invalid-google-credential` | — | The Google credential could not be validated. | Ask the user to sign in with Google again. |
| `USERS_GOOGLE_NOT_LINKED` | 401 | `google-not-linked` | — | No Google link: 401 on Google sign-in (the default status shown), 404 on unlink. | On sign-in, tell the user to use another method; on unlink, refresh the profile state. |
| `USERS_GOOGLE_EMAIL_UNUSABLE` | 409 | `google-email-unusable` | — | Google reports an address that cannot be used. | Show the inline message. |

### TOTP second factor (5)

The authenticator app and the trusted devices that can skip it (DEC-56).

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_TOTP_ALREADY_ACTIVE` | 409 | `totp-already-active` | — | TOTP is already active on the account. | Refresh the security card. |
| `USERS_TOTP_NOT_ACTIVE` | 409 | `totp-not-active` | — | TOTP is not active on the account. | Refresh the security card. |
| `USERS_TOTP_SETUP_REQUIRED` | 409 | `totp-setup-required` | — | A TOTP code was confirmed with no setup pending. | Restart the setup. |
| `USERS_TOTP_SETUP_CONFLICT` | 409 | `totp-setup-conflict` | — | Two TOTP changes raced and this one lost. | Reload and retry. |
| `USERS_TRUSTED_DEVICE_NOT_FOUND` | 404 | `trusted-device-not-found` | — | Renaming or removing a trusted device (`/trusted-devices/{id}`) whose id is unknown, belongs to another account or has expired; the three cases share one answer on purpose. | Reload the trusted-device list; the device is already gone, so there is nothing to retry. |

### Terms of service (10)

Publishing, scheduling and accepting terms versions.

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `USERS_TERMS_VERSION_OUTDATED` | 400 | `validation` | `currentVersion` (string) | The accepted terms are not the current ones. | Reload the current terms and ask again. |
| `USERS_TERMS_COOLDOWN_NOT_ELAPSED` | 409 | `terms-cooldown-not-elapsed` | `nextAllowedDate` (string, ISO-8601 instant); root copy `next_allowed_date` | Publishing a new version before the configured cooldown elapsed. | Show the date when it is allowed. |
| `USERS_TERMS_VERSION_ALREADY_SCHEDULED` | 409 | `terms-version-already-scheduled` | — | Another version is already SCHEDULED. | Refresh the version list. |
| `USERS_TERMS_VERSION_NOT_DELETABLE` | 409 | `terms-version-not-deletable` | — | Only a DRAFT version can be deleted. | Hide or disable the delete action. |
| `USERS_TERMS_PENDING` | 403 | `terms-pending` | — | The TERMS gate: the current version must be accepted before continuing. Same 403 gate family as pending-account. | Go to the accept-terms screen. |
| `USERS_TERMS_VERSION_NOT_FOUND` | 404 | `terms-version-not-found` | — | No live terms version matches the id or `versionCode`. | Refresh the version list. |
| `USERS_TERMS_VERSION_NOT_DRAFT` | 409 | `terms-version-not-draft` | — | The version is not a DRAFT, so it cannot be scheduled. | Refresh the version list. |
| `USERS_TERMS_VERSION_NOT_SCHEDULED` | 409 | `terms-version-not-scheduled` | — | The version is not SCHEDULED, so its schedule cannot be cancelled. | Refresh the version list. |
| `USERS_TERMS_VERSION_CODE_REGRESSIVE` | 409 | `terms-version-code-regressive` | `activeVersionCode` (string); root copy `active_version_code` | The draft's code is not higher than the ACTIVE version's. | Ask for a higher version code. |
| `USERS_TERMS_VERSION_NOT_ACCEPTABLE` | 409 | `terms-version-not-acceptable` | — | Only an ACTIVE or SCHEDULED version can be accepted. Defined, but no endpoint emits it today. | Treat it as a conflict: refresh the terms. |

### Validation field codes (9)

These nine codes appear **only** inside `errors[]` items, never as the top-level `code`: the response itself is `VALIDATION_ERROR` (HTTP 400). The HTTP column is the status of that response.

| `code` | HTTP | `type` | `params` | When it happens | What the frontend should do |
|---|---|---|---|---|---|
| `VALIDATION_REQUIRED` | 400 | `validation` | — | A required field is missing or blank (also a missing request parameter or header). | Mark the field as required. |
| `VALIDATION_TOO_SHORT` | 400 | `validation` | `min` (number), `unit` (string: `characters`, `items`) | Shorter than allowed. | Show a minimum-length message with `min`. |
| `VALIDATION_TOO_LONG` | 400 | `validation` | `max` (number; absent when the constraint has no bound), `unit` (string) | Longer than allowed. | Show a maximum-length message with `max`. |
| `VALIDATION_OUT_OF_RANGE` | 400 | `validation` | `min` (number), `max` (number); either may be absent | Outside the allowed numeric range. | Show a range message with the bounds present. |
| `VALIDATION_INVALID_FORMAT` | 400 | `validation` | — | The format is wrong (also a path or query value that cannot be converted, or an unreadable body, with `field: null`). | Show the field as malformed. |
| `VALIDATION_INVALID_VALUE` | 400 | `validation` | `allowed` (string[], sorted; optional) | The value is not acceptable, e.g. outside a closed set. The value itself is never echoed. | Show the field as invalid; list `allowed` when present. |
| `USERS_PASSWORD_TOO_COMMON` | 400 | `validation` | — | Field `password`: it is on the list of common passwords. | Show the password-too-common message. |
| `USERS_PASSWORD_MISMATCH` | 400 | `validation` | — | Field `password_confirmation`: it differs from the password. | Show the mismatch message on the confirmation field. |
| `USERS_PASSWORD_SAME_AS_CURRENT` | 400 | `validation` | — | Field `new_password`: it is the same as the current password (password change). | Ask for a different password on the new password field. |
| `USERS_CONTAINS_HTML` | 400 | `validation` | — | The text contains HTML, which is never accepted. | Show the no-markup message on the field. |

### Data-subject rights (ARCO)

| Code | Status | Type | Params | When | What the front does |
|---|---|---|---|---|---|
| `USERS_DATA_REQUEST_NOT_FOUND` | 404 | `data-request-not-found` | — | No such request, or it belongs to someone else or another organization (anti-enumeration: the two cases look the same). | Show a not-found state. |
| `USERS_DATA_REQUEST_ALREADY_OPEN` | 409 | `data-request-already-open` | `type` (string) | The person already has an open request of this type. | Link to the open request. |
| `USERS_DATA_REQUEST_INVALID_STATE` | 409 | `data-request-invalid-state` | `status` (string) | The action does not apply in the current state of the request. | Refresh the request. |
| `USERS_DATA_REQUEST_RATE_LIMITED` | 429 | `data-request-rate-limited` | `retry_after_seconds` | Five requests were filed in the last 24 hours. | Show when the person can try again. |
| `USERS_DATA_REQUEST_REQUESTER_NOT_ALLOWED` | 403 | `data-request-requester-not-allowed` | `requester_type` (string) | A successor (`HEIR`) may only request access. | Restrict the type selector. |
| `USERS_DATA_REQUEST_OWN` | 403 | `data-request-own` | — | Someone tried to act on their own request (only the person desists; nobody verifies, decides or executes their own). | Disable the action. |
| `USERS_PRIVACY_CONFIRMATION_REQUIRED` | 403 | `privacy-confirmation-required` | — | The action needs the fresh password and second-factor code, and they were not sent. | Open the strong-confirmation dialog. |
| `USERS_PRIVACY_SCOPE_MISMATCH` | 400 | `privacy-scope-mismatch` | — | The typed scope (request number, name) does not match. | Ask the person to type it again. |
| `USERS_SEALED_IDENTITY_UNAVAILABLE` | 404 | `sealed-identity-unavailable` | — | There is no sealed identity for that account in the caller scope, or its retention term already ended (the identity is gone for good). | Show "not available"; do not distinguish the cases. |
| `USERS_EVIDENCE_TYPE_NOT_ALLOWED` | 415 | `evidence-type-not-allowed` | `allowed` | The evidence file is not a PDF, JPEG or PNG (the content is checked, not the name). | Ask for another file. |
| `USERS_EVIDENCE_TOO_LARGE` | 413 | `evidence-too-large` | `max_bytes` | The evidence file is larger than the limit (5 MB by default). | Ask for a smaller file. |
| `USERS_EVIDENCE_NOT_FOUND` | 404 | `evidence-not-found` | none | The evidence id does not exist, is not the caller's, or was already used. | Upload the file again. |
| `USERS_DATA_BATCH_INVALID_STATE` | 409 | `data-batch-invalid-state` | `reason` | The batch does not allow the action now (not approved, in quarantine, already decided, covers the whole institution). | Show the reason and refresh the batch. |
| `USERS_DATA_BATCH_DAILY_LIMIT` | 409 | `data-batch-daily-limit` | `daily_limit` | The organization already reached the number of erasures it may run per day. | Run the batch tomorrow or split it. |
| `USERS_PRIVACY_ELEVATION_REQUIRED` | 403 | `privacy-elevation-required` | — | A sensitive read needs an active privacy elevation (10 minutes by default). | Ask for password and code, then retry. |
| `USERS_PRIVACY_TOTP_REQUIRED` | 403 | `privacy-totp-required` | — | Whoever resolves requests must have an authenticator app (TOTP) enabled. Never satisfied by a trusted device or the e-mail code. | Send the person to enable TOTP. |
| `USERS_RETENTION_TERM_REFUSED` | 422 | `retention-term-refused` | `reason` (string: `BELOW_PLATFORM_FLOOR`, `TERM_CANNOT_BE_ZERO`, `CATEGORY_A_NOT_EXTENDABLE`, `FIXED_TERM_ONLY_SHORTER`, `NEGATIVE_TERM`), `data_key` | A retention term breaks the platform floors. | Show the reason on the term. |
| `USERS_RETENTION_TEMPLATE_INVALID_STATE` | 409 | `retention-template-invalid-state` | `status` (string) | The template state does not allow the action (for example publishing a published template). | Refresh the template. |
| `USERS_RETENTION_SECOND_APPROVER_REQUIRED` | 409 | `retention-second-approver-required` | — | The template has a term below the recommended one for category C and needs a second admin of the organization. | Ask another admin to approve. |

<!-- catalog:end -->

Totals: 105 constants in `UsersErrorCode`, 105 rows above, each exactly once.
Of them, `USERS_SESSION_SUPERSEDED` and `USERS_TERMS_VERSION_NOT_ACCEPTABLE` are
defined but no endpoint emits them today (see *Not emitted today*).

### Status that differs from the table

| `code` | Default (table) | Also answered with |
|---|---|---|
| `USERS_GOOGLE_NOT_LINKED` | 401 (Google sign-in) | 404 (unlink) |
| `VALIDATION_ERROR` | 400 | any other 4xx that reaches the fallback with its own status |
| `INTERNAL_ERROR` | 500 | any other 5xx that reaches the fallback with its own status |

### Not emitted today

`USERS_SESSION_SUPERSEDED` (deprecated legacy single-session contract) and
`USERS_TERMS_VERSION_NOT_ACCEPTABLE` are kept in the enum because a code is
never removed; the frontend may keep a branch for them but will not see them.

## Codes with a generic type

`type` is not enough to tell errors apart. Several codes share a slug:

| Slug | Codes that carry it |
|---|---|
| `validation` | `VALIDATION_ERROR`, `PAYLOAD_TOO_LARGE`, `USERS_TERMS_VERSION_OUTDATED`, `USERS_CANNOT_DEACTIVATE_SELF`, `USERS_CANNOT_CHANGE_OWN_ROLE`, `USERS_CANNOT_CLOSE_CURRENT_SESSION`, `USERS_ONBOARDING_TOUR_INCOMPLETE`, `USERS_EMAIL_ALREADY_WHITELISTED`, `USERS_EMAIL_WHITELISTED_UNDER_OTHER_ROLE`, `USERS_WHITELIST_REQUEST_ALREADY_RESOLVED`, and the field codes `VALIDATION_*`, `USERS_PASSWORD_TOO_COMMON`, `USERS_PASSWORD_MISMATCH`, `USERS_PASSWORD_SAME_AS_CURRENT`, `USERS_CONTAINS_HTML` (these last only inside `errors[]`) |
| `route-not-found` | `ROUTE_NOT_FOUND`, `METHOD_NOT_ALLOWED` |
| `service-unavailable`, `storage-unavailable`, `course-unavailable`, `google-unavailable` | all four are `SERVICE_UNAVAILABLE` |
| `bad-gateway`, `provider-unavailable` | both are `BAD_GATEWAY` (`provider-unavailable` is the only one emitted today) |
| `duplicate-email` | also the type of any uniqueness-violation answer, whatever its code (see the known exceptions) |

Eight of the codes that carry `validation` are business rules with a `400`, not
field errors: an old client that branches on `type == validation` treats
`USERS_TERMS_VERSION_OUTDATED` or `USERS_CANNOT_DEACTIVATE_SELF` as a form
error. **Only `code` tells them apart.**

The same happens in the gateway: its `GATEWAY_REQUEST_REJECTED` (any 4xx
without a code of its own) and `INTERNAL_ERROR` both use `unexpected-error`.

## Codes shared with the gateway

Ten codes exist in both services with the same name and the same HTTP status,
so the frontend needs **one branch per code, whoever answered**. The list is the
one pinned by `SharedErrorCodesContractTest` of the gateway (PR #63, branch
`feature/9824-gateway-error-contract`). The two repos share no module: that
list is the contract both sides must keep. `ErrorCodeCatalogTest` checks every
row between the `shared:begin` and `shared:end` markers against
`UsersErrorCode` (status and default `type`), so a rename or a change on this
side fails the build here and the table, and then the gateway list, must be
updated by hand.

<!-- shared:begin -->
| `code` | HTTP | users `type` | gateway `type` | Same `type`? |
|---|---|---|---|---|
| `UNAUTHENTICATED` | 401 | `not-authenticated` | `not-authenticated` | yes |
| `FORBIDDEN` | 403 | `access-denied` | `access-denied` | yes |
| `ROUTE_NOT_FOUND` | 404 | `route-not-found` | `route-not-found` | yes |
| `METHOD_NOT_ALLOWED` | 405 | `route-not-found` | `method-not-allowed` | **no** |
| `SERVICE_UNAVAILABLE` | 503 | `service-unavailable` (default; also `storage-unavailable`, `course-unavailable`, `google-unavailable`) | `service-unavailable` | **no** (variants) |
| `INTERNAL_ERROR` | 500 | `internal-error` | `unexpected-error` | **no** |
| `USERS_SESSION_CLOSED` | 401 | `session-closed` | `session-closed` | yes |
| `USERS_PENDING_ACCOUNT` | 403 | `pending-account` | `pending-account` | yes |
| `USERS_PASSWORD_CHANGE_REQUIRED` | 403 | `password-change-required` | `password-change-required` | yes |
| `USERS_ONBOARDING_PENDING` | 403 | `onboarding-pending` | `onboarding-pending` | yes |
<!-- shared:end -->

The `params` of the shared codes agree: `USERS_PENDING_ACCOUNT` carries
`accountStatus` on both sides and `SERVICE_UNAVAILABLE` carries
`retryAfterSeconds` only when the gateway answers (users sends none).

The gateway also has codes users never sends: `GATEWAY_RATE_LIMITED`,
`GATEWAY_SERVICE_OVERLOADED`, `GATEWAY_UPSTREAM_UNAVAILABLE`,
`GATEWAY_ASSESSMENT_REVOKED`, `GATEWAY_INVALID_AUDIENCE` and
`GATEWAY_REQUEST_REJECTED`; see the gateway catalog.

One of them overlaps with a users code: a 429 is `GATEWAY_RATE_LIMITED` when the
gateway limits a route and `USERS_TOO_MANY_ATTEMPTS` when users limits attempts.
Both carry `type` `too-many-attempts`, `Retry-After` and
`params.retryAfterSeconds`, so the frontend handles the wait in one branch (see
the frontend guide).

### Known divergences

- `METHOD_NOT_ALLOWED`: users answers 405 with `type` `route-not-found`
  (the `ErrorTypes` constant it always had); the gateway answers
  `method-not-allowed`.
- `INTERNAL_ERROR`: users answers 500 with `type` `internal-error`; the gateway
  keeps `unexpected-error` because other services key on it.
- `SERVICE_UNAVAILABLE`: users uses four types (the default plus one per
  dependency), the gateway one. The `dependency` param names which dependency
  failed on the users side.

`type` stays unchanged on both sides, so `code` is what unifies the answers.

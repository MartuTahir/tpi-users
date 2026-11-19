# Frontend guide: handling API errors by `code`

Audience: the frontend team (tpi-frontend, Angular). Nothing here is
implemented in the frontend by this change; it is the plan and the reference.

Companion of [ERROR-CODES.md](ERROR-CODES.md), the catalog of every `code`
tpi-users sends (the gateway has its own catalog:
[tpi-api-gateway `docs/ERROR-CODES.md`](https://github.com/2026-P4-BE/tpi-api-gateway/blob/develop/docs/ERROR-CODES.md),
available once PR #63 of the gateway is merged). The codes the two services
share are listed in the *Codes shared with the gateway* section of the catalog.

## The rule

1. **Switch on `code`.** It is a stable string (`USERS_SESSION_CLOSED`,
   `GATEWAY_RATE_LIMITED`, ...) and is never renamed or reused.
2. **Never parse `title` or `detail`.** They are for humans and logs, they can
   change wording at any time, and some (`detail` of a validation error) are
   built from field names.
3. **`type` and `status` stay only for compatibility.** Several codes share one
   `type` (for instance eight business rules answer `validation`), so `type` cannot
   tell them apart. Keep reading it only as the fallback described below.
4. **An unknown `code` falls back by HTTP status**, never to a crash and never
   to "log the user out". See *Unknown codes*.

The body is `application/problem+json` with `type`, `title`, `status`, `detail`,
`instance`, optional `request_id`, plus `code`, `params`, `errors`,
`timestamp`. Keys inside `params` are camelCase; top-level keys are snake_case
(the frontend's case-converter turns them into camelCase on arrival, so the
code sees `requestId`).

## What the interceptor does today

All of this is the current code of `develop`.

**Pipeline** (`app.config.ts`): `adminErrorInterceptor`, `loggingInterceptor`,
`authInterceptor`, `caseConverterInterceptor`. The error body is already
camelCased when `authInterceptor` sees it (`request_id` is `requestId`,
`retry_after_seconds` is `retryAfterSeconds`; `params` keys were camelCase
already; the *values* of `errors[].field` are untouched).

**Model** (`core/models/problem-details.model.ts`):

- `ProblemDetails` declares `type, title, status, detail, instance, requestId`
  and the optional `retryAfterSeconds`, `currentRole`, `reason`. It has **no**
  `code`, `params` or `errors`.
- `ErrorTypeSlug` is a union of the slugs (the last segment of `type`);
  `problemTypeSlug()` extracts it.
- `ERROR_MESSAGES` is the Spanish copy per slug, `errorMessageKey(slug)` is
  `errors.byType.<slug>`, and `ApiError` wraps `{ problem, slug }` with the
  translated agreed message (or the Spanish copy, or `detail || title`).

**`auth.interceptor.ts`** only handles a response that is an object with a string
`type` and a numeric `status`; anything else is rethrown untouched. Then it
computes the slug and switches on it:

| Slug | What it does |
|---|---|
| `session-closed`, `session-superseded`, `not-authenticated` | Unless the request has `SILENT_AUTH_CHECK`: `authService.clearLocalSession()` (not `tokenStore.clear()`, so the silent-refresh timer stops) and navigate to `/login?reason=<slug>` when not already there. |
| `pending-account` | Navigate to `/account-pending`. |
| `account-suspended` | Same as `session-closed`: `authService.clearLocalSession()` and navigate to `/login?reason=account-suspended`. A suspension is never a pending validation. `GET /me` skips the gate and answers 200 with `account_status: SUSPENDED`: treat that the same way. Deploy the frontend that knows this slug before the users-service that emits it; an older frontend only toasts it. |
| `password-change-required` | Navigate to `/change-password`. |
| `onboarding-pending` | Navigate to `/onboarding`, except under `/onboarding` or `/vinculacion/callback`. |
| `terms-pending` | `tokenStore.patchClaims({ termsReacceptanceRequired: true })`, navigate to `/accept-terms`. |
| `service-unavailable` | Retry **once** after `Retry-After` seconds (header only; defaults to 1; guarded by the `RETRIED_503` context token). If the retry fails, toast (unless `SKIP_ERROR_TOAST`) and rethrow; a different error on the retry goes through the same switch again. |
| anything else | Toast `apiError.message` unless the slug is in `INLINE_HANDLED` (a list of 51 slugs the screens show inline) or the request sets `SKIP_ERROR_TOAST`. |

Every branch rethrows an `ApiError`.

**Other readers of the error.**

- `AuthService.restoreSession()` treats `pending-account`, `password-change-required`
  and `onboarding-pending` (by `ApiError.slug`) as gates and keeps the session.
- `TokenStoreService.clear()` broadcasts `session-cleared` to the other tabs;
  `clearRemote()` sends them to `/login?reason=session-closed`.
- `core/http/blob-problem.ts` parses the problem JSON of failed downloads by hand
  (`request_id`, `retry_after_seconds`).
- Three features already read a `code`, each from a different contract:
  accounting maps the Accounting service `code` (`ACCOUNTING_ACCOUNT_NOT_FOUND`,
  `UNAUTHENTICATED`, `SERVICE_UNAVAILABLE`, ...) with the slug as fallback
  (`accounting-error.ts`, it already matches this catalog for the common codes);
  ai-consumption reads the llm-service `error` extension, not `code`
  (`consumption-error.ts`); trigger-catalog reads a nested `error.code`
  from its own payload. They are not affected by this catalog.
- i18n: the dictionaries (`src/assets/i18n/en.json`, `es.json`) hold
  `errors.unexpected` and `errors.byType.<slug>` (54 entries, Transloco
  `{{ param }}` interpolation). `translatedAgreedMessage()` returns
  `undefined` for a slug with no agreed message, and the toast then falls back to
  `detail` (the backend's technical text).

Gaps this exposes, all solved by reading `code`:

- Gateway-only slugs are not in `ErrorTypeSlug` (`service-overloaded`,
  `gateway-upstream-unavailable`, `assessment-revoked`) and the shared
  `unexpected-error`, `internal-error`, `bad-gateway`, `method-not-allowed` either:
  they toast the raw `detail`.
- `too-many-attempts` is one slug for two different codes (`USERS_TOO_MANY_ATTEMPTS`
  and `GATEWAY_RATE_LIMITED`) and is inline-handled, so a gateway rate limit
  produces no message at all.
- Only `service-unavailable` is retried, and only from the header.

## Equivalence: type slug to `code`

Each pair was checked against `ErrorTypes`/`UsersErrorCode` (users) and
`GatewayErrorCode` (gateway).

| Interceptor slug (today) | `code` | Sent by |
|---|---|---|
| `session-closed` | `USERS_SESSION_CLOSED` | users and gateway |
| `session-superseded` | `USERS_SESSION_SUPERSEDED` | nobody today (deprecated) |
| `not-authenticated` | `UNAUTHENTICATED` | users and gateway |
| `pending-account` | `USERS_PENDING_ACCOUNT` | users and gateway |
| `account-suspended` | `USERS_ACCOUNT_SUSPENDED` | users |
| `password-change-required` | `USERS_PASSWORD_CHANGE_REQUIRED` | users and gateway |
| `onboarding-pending` | `USERS_ONBOARDING_PENDING` | users and gateway |
| `terms-pending` | `USERS_TERMS_PENDING` | users |
| `access-denied` | `FORBIDDEN` | users and gateway |
| `route-not-found` | `ROUTE_NOT_FOUND` (and, from users only, `METHOD_NOT_ALLOWED`) | users and gateway |
| `service-unavailable` | `SERVICE_UNAVAILABLE` (users also sends it with the slugs `storage-unavailable`, `course-unavailable`, `google-unavailable`) | users and gateway |
| `too-many-attempts` | `USERS_TOO_MANY_ATTEMPTS` **or** `GATEWAY_RATE_LIMITED` | users / gateway |
| `invalid-audience` | `GATEWAY_INVALID_AUDIENCE` | gateway |

**The same code arrives whether the gateway or users cut the request.**
`UNAUTHENTICATED`, `USERS_SESSION_CLOSED`, `USERS_PENDING_ACCOUNT`,
`USERS_PASSWORD_CHANGE_REQUIRED` and `USERS_ONBOARDING_PENDING` are emitted by
both services with the same name and status, so the interceptor needs exactly one
branch per code. It must not care who answered (the `type` is the same for these
five; for `METHOD_NOT_ALLOWED`, `INTERNAL_ERROR` and `SERVICE_UNAVAILABLE` it
differs, which is one more reason not to look at it).

Every other slug maps one-to-one to the constant of the same name:
`USERS_` + the slug in SCREAMING_SNAKE (`invalid-code` is `USERS_INVALID_CODE`,
`duplicate-email` is `USERS_DUPLICATE_EMAIL`); the exceptions are the generic
ones in the table above. The full list is the catalog.

**Pitfall when moving `service-unavailable` to a code.** Today the retry runs only
for the slug `service-unavailable`; `course-unavailable`, `google-unavailable` and
`storage-unavailable` are inline-handled and never retried. All four are the code
`SERVICE_UNAVAILABLE`. To keep the behavior, retry on the code **and** on
`params.dependency` being absent (the plain breaker or generic 503), and let the
screens that handle a named dependency (`courses`, `google`, `storage`) keep
doing it.

## Safe transition

Read `code`; fall back to the slug while some answer may still lack it (an older
deploy of users or the gateway):

```ts
const code = problemCode(problem); // problem.code ?? CODE_BY_SLUG[slug] ?? null
switch (code) {
  case 'USERS_SESSION_CLOSED':
  case 'USERS_SESSION_SUPERSEDED':
  case 'UNAUTHENTICATED':
    /* same body as today's session-closed / not-authenticated branch */
}
```

`CODE_BY_SLUG` is the equivalence table above, kept in one place. Every error
already carries `code` once users and the gateway (PR #63) are deployed, so the
map is only a bridge; remove it when no environment can answer without `code`.

## Translation

Today: `errors.byType.<slug>`. Proposal: add `errors.byCode.<CODE>` next to it,
with the same Transloco `{{ param }}` interpolation, and look messages up in this
order:

1. `errors.byCode.<CODE>` (with `params` as the interpolation values).
2. `errors.byType.<slug>` (what exists today; keeps working during the migration).
3. `errors.byStatus.<status>` for the generic ones (`401`, `403`, `404`, `409`,
   `429`, `5xx`).
4. `errors.unexpected` (exists already).

Never fall back to `detail` in production UI.

```json
{
  "errors": {
    "byCode": {
      "USERS_TOO_MANY_ATTEMPTS": "Too many attempts. Try again in {{ retryAfterSeconds }} seconds.",
      "GATEWAY_RATE_LIMITED": "Too many requests. Try again in {{ retryAfterSeconds }} seconds.",
      "PAYLOAD_TOO_LARGE": "The upload is too big (limit: {{ max }} bytes).",
      "USERS_ALREADY_REGISTERED_OTHER_ROLE": "That e-mail is already registered as {{ currentRole }}."
    },
    "byStatus": { "403": "You do not have permission to do this.", "5xx": "Something went wrong. Please try again." },
    "validation": {
      "VALIDATION_REQUIRED": "This field is required.",
      "VALIDATION_TOO_SHORT": "Use at least {{ min }} {{ unit }}.",
      "VALIDATION_TOO_LONG": "Use at most {{ max }} {{ unit }}.",
      "VALIDATION_OUT_OF_RANGE": "The value is out of range.",
      "VALIDATION_INVALID_FORMAT": "The format is not valid.",
      "VALIDATION_INVALID_VALUE": "The value is not valid.",
      "USERS_PASSWORD_TOO_COMMON": "That password is too common.",
      "USERS_PASSWORD_MISMATCH": "The passwords do not match.",
      "USERS_CONTAINS_HTML": "HTML is not allowed here."
    }
  }
}
```

Notes:

- The set of `params` keys of each code is in the catalog; only interpolate keys
  listed there. `params` can be missing keys (`{}`), so give every message a
  sensible reading when a variable is absent, or check with `i18n.has()` first.
- `unit` of the validation params is a machine word (`characters`, `items`, `bytes`,
  `words`): translate it, do not print it as is.
- Keep the *Spanish copy* in `ERROR_MESSAGES` only as the offline fallback it is
  today.

## Validation (`errors[]`)

A field-level `400` has `code: "VALIDATION_ERROR"` and one item per field:
`{ field, code, params }` (full shape in the catalog). To show them:

1. Convert `field` to the form control name: `field` is the **wire** name
   (snake_case, e.g. `full_name`) and the case converter does not change values;
   use `snakeToCamel` from `core/utils/case-converter.util`. A dotted path with
   indexes (`items[0].name`) is a nested control path.
2. Set the error on the control, keeping the code and params, and render it with
   `errors.validation.<code>`:
   `control.setErrors({ server: { code, params } })`. Clear it on the next value
   change.
3. `field: null` or a field the form does not have: show it once above the form
   (for example "the request body is not valid").
4. Business-rule `400`s (for instance `USERS_INVALID_PASSWORD`,
   `USERS_CANNOT_DEACTIVATE_SELF`) have `errors: []`: show their own message, not a
   field error.

`USERS_PASSWORD_TOO_COMMON`, `USERS_PASSWORD_MISMATCH` and `USERS_CONTAINS_HTML` are
field codes (they appear only inside `errors[]`); the top-level code of that
response is still `VALIDATION_ERROR`.

## Retries and waiting

| `code` | HTTP | Header | `params` |
|---|---|---|---|
| `GATEWAY_RATE_LIMITED` | 429 | `Retry-After` | `retryAfterSeconds` |
| `GATEWAY_SERVICE_OVERLOADED` | 503 | `Retry-After` | `retryAfterSeconds` |
| `GATEWAY_UPSTREAM_UNAVAILABLE` | 503 | `Retry-After` | `retryAfterSeconds` |
| `SERVICE_UNAVAILABLE` | 503 | `Retry-After` when the gateway answers; **none** from users | `retryAfterSeconds` when the header is present |
| `USERS_TOO_MANY_ATTEMPTS` | 429 | `Retry-After` | `retryAfterSeconds` (and the root `retry_after_seconds`) |
| `USERS_ASSET_BUSY` | 429 | `Retry-After` | `retryAfterSeconds` (always 2 today) |

Where both exist, the header and `params.retryAfterSeconds` are the same number:
whole seconds, rounded up, minimum 1 (400 ms is `1`, 1500 ms is `2`) in the
gateway, and the ceiling of the lock time in users. Read `params.retryAfterSeconds`
and fall back to the header; if neither is there (an unmapped 503 has no known
wait), use a short default (the interceptor uses 1 second today).

What to do with it:

- **Automatic retry, once, for idempotent requests:** `SERVICE_UNAVAILABLE`
  (without a named `dependency`), `GATEWAY_SERVICE_OVERLOADED`,
  `GATEWAY_UPSTREAM_UNAVAILABLE`, `USERS_ASSET_BUSY`.
- **Do not auto-retry, show a countdown and disable the action:**
  `USERS_TOO_MANY_ATTEMPTS`, `GATEWAY_RATE_LIMITED` (retrying early only extends
  the lock).

`USERS_TOO_MANY_ATTEMPTS` and `GATEWAY_RATE_LIMITED` are two codes for one
client behavior. They differ on purpose (an attempt limit of an account in
users, a request limit on a route in the gateway), but both are a 429 with
`type` `too-many-attempts`, `Retry-After` and `params.retryAfterSeconds`. Handle
the wait in **one** branch that accepts both codes; you may still translate them
with different texts.

## Unknown codes

A code that is not in the frontend's table (a new backend deploy, another
service) falls back by `status`, in this order:

| `status` | Fallback |
|---|---|
| 401 | Generic "could not authenticate" message. Do **not** clear the session unless the code is `UNAUTHENTICATED`, `USERS_SESSION_CLOSED` or `USERS_SESSION_SUPERSEDED` (a 401 is also the answer to a wrong password or a Google sign-in without a link). |
| 403 | Generic "no permission". Navigate only for the known gate codes. |
| 404 | Generic "not found". |
| 409 | "It changed meanwhile, reload and retry". |
| 429 | Generic "too many attempts" with `retryAfterSeconds` when present. |
| other 4xx | `errors.byStatus.4xx` (generic invalid request). |
| 503 | One automatic retry as above, then the generic error. |
| other 5xx | `errors.byStatus.5xx`. |

Always show `requestId` (when present) in the "report this problem" affordance.

## TypeScript sketch

Illustrative, not implemented anywhere:

```ts
/** What the API sends (keys already camelCased by the case converter). */
export interface ApiProblem {
  type: string;
  title: string;
  status: number;
  detail: string;
  instance: string;
  requestId?: string;
  code?: string; // missing only on an answer from an older deploy
  params?: Record<string, string | number | boolean | string[]>;
  errors?: { field: string | null; code: string; params: Record<string, unknown> }[];
  timestamp?: string;
}

/** The code to switch on: `code`, else the one the type slug implies, else null. */
export function problemCode(p: ApiProblem): string | null {
  if (p.code) return p.code;
  const slug = p.type.split('/').pop() ?? '';
  return CODE_BY_SLUG[slug] ?? null; // the equivalence table above
}
```

## Recommended migration order

1. **Model, no behavior change.** Add `code`, `params`, `errors` to
   `ProblemDetails`, expose `code` on `ApiError`, add `problemCode()` and
   `CODE_BY_SLUG`. Ship.
2. **Gates in the interceptor.** Switch the five shared codes
   (`UNAUTHENTICATED`, `USERS_SESSION_CLOSED`, `USERS_PENDING_ACCOUNT`,
   `USERS_PASSWORD_CHANGE_REQUIRED`, `USERS_ONBOARDING_PENDING`) plus
   `USERS_SESSION_SUPERSEDED` and `USERS_TERMS_PENDING` to `problemCode()`,
   keeping the existing specs green (the specs already cover each of them).
   Same for `AuthService.restoreSession()`.
3. **Retries and rate limits.** Read `params.retryAfterSeconds` (header as
   fallback), add the gateway codes (`GATEWAY_*`), keep the dependency-aware
   rule for `SERVICE_UNAVAILABLE`. This is the one that fixes today's missing message for a
   gateway rate limit.
4. **Translations.** Add `errors.byCode.*` and the lookup order above; keep
   `errors.byType.*` as the fallback.
5. **Validation.** Render `errors[]` per field with `errors.validation.*`, form by
   form, starting with the registration and password screens.
6. **Screens.** Move each feature's inline-handled list from slugs to codes, one
   feature at a time (provider linking, Google, avatar/banner, TOTP, terms).
7. **Cleanup.** When no deployed gateway or users can answer without `code`,
   drop `CODE_BY_SLUG`, the slug switch and `ErrorTypeSlug` where unused.

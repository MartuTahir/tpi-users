# Attendance device signals

**Component:** `users-service` (`auth` module)
**Status:** implemented (attendance module, phase 3)
**Scope:** the device cookie, the device history and the internal endpoint the course service uses
to raise suspicion alerts in QR classes. The alerts only warn a professor; nothing here decides
whether attendance is accepted.

## 1. Device cookie

After a login that issues a session (2FA verify, Google sign-in, invitation redeem, staff
invitation), the response sets the `fu_did` cookie. A valid id the browser already sent is sent
again unchanged, so each login renews `Max-Age`; without one a new id is minted:

| Attribute | Value |
|---|---|
| Value | random UUID, minted by `ClientContextResolver` |
| Flags | `HttpOnly; Secure` (follows `users.cookie.secure`); `SameSite=Strict` |
| Path | `/api/`, so it reaches every service behind the gateway |
| Max-Age | `users.device-history.cookie-ttl` (default `P730D`), renewed on every login |

A value that is not a UUID is treated as missing and replaced. The cookie says nothing about the
hardware: it only tells two logins of the same browser apart from two browsers.

## 2. Device history (Redis)

Written by `AuthService.issueTokenPair`, **after** the session is stored, so a pair is never older
than the session that created it.

```text
device-users:{deviceId} -> hash  userId   -> "firstSeenMs:expiresAtMs"
user-devices:{userId}   -> hash  deviceId -> "firstSeenMs:expiresAtMs"
```

`firstSeen` is kept on later logins; only the expiry moves. A pair lives
`users.device-history.retention` (default `P730D`) from its last login. Expired pairs are ignored
on read, and the next login that touches either hash of a pair removes its expired pairs
(`HDEL`); a hash is also dropped whole `retention` after its last write. **The right retention is still pending with the courses team**: keep it configurable.
Raw device ids are never logged and never returned to the front.

## 3. Internal endpoint

`POST /api/users/attendance/device-signals`, service scope `users.attendance-device.read`
(audience `users-service`). Persons and services without the scope get `403 access-denied`.

Request (`snake_case`):

```json
{ "student_id": "…", "device_id": "…|null", "session_id": "…",
  "other_student_ids_in_class": ["…"], "cohort_student_ids": ["…"] }
```

Response:

```json
{ "known_devices_count": 1, "device_known_for_student": false,
  "device_used_by_other_student_ids": ["…"], "device_shared_in_class_with": ["…"],
  "device_used_by_cohort_student": true,
  "session_started_at": "2026-10-15T15:00:00Z" }
```

The answer is **relative to the student's current session** (`session_id`, started at
`session_started_at`). Because the login records the device, a pair created by that very login must
not count as known, or no device would ever be new:

- `known_devices_count`: devices of the student whose pair is older than the session.
- `device_known_for_student`: the presented device is one of them.
- `device_used_by_other_student_ids`: any other user with a pair on the device (at most
  `users.device-history.max-ids-per-lookup`; the course service keeps only students of the cohort).
- `device_shared_in_class_with`: the users of the device that appear in `other_student_ids_in_class`
  (computed before the limit above).
- `device_used_by_cohort_student`: any user of the device is in `cohort_student_ids` (optional in the
  request, up to 5000; `false` when omitted). Computed before the limit above, so a cohort student is
  never hidden by it. The listed ids are the most recent users first.
- `session_started_at`: `null` when the session is unknown. Then every pair counts as known, so
  the worst case is a missing alert, never a false one.

Known limitation: a new device keeps counting as new for as long as the session that introduced it
lives (up to the refresh lifetime). A new login on that browser makes it known.

## 4. Mapping to alerts (course service)

See `tpi-course` `DeviceAlertRules`. `SHARED_DEVICE` (HIGH) uses `device_shared_in_class_with`;
`OTHER_STUDENT_DEVICE` (HIGH) uses `device_used_by_cohort_student` and
`device_known_for_student`; `POSSIBLE_INCOGNITO` (MEDIUM) uses `known_devices_count == 0` and
`session_started_at`; `NEW_DEVICE` (MEDIUM) uses `known_devices_count > 0` and
`device_known_for_student`.

## 5. How far the signals can be trusted

`fu_did` is a random id that the browser sends back; users-service does not sign it. Any well-formed
UUID is accepted, so a student can copy another's id or clear the cookie. The signals are hints for the
professor, never proof of fraud: they must not reject an attendance, and the screens that show them must
say so.

## 6. Configuration

| Property | Default | Meaning |
|---|---|---|
| `users.device-history.retention` | `P730D` | life of a user-browser pair after its last login |
| `users.device-history.cookie-ttl` | `P730D` | life of the `fu_did` cookie |
| `users.device-history.max-ids-per-lookup` | `50` | most user ids listed for one device |
| `users.scopes.catalog` | adds `users.attendance-device.read:users-service` | scope the course service requests |

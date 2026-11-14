# Trusted-device Lua scripts: reference

Companion to [SPEC-trusted-devices.md](SPEC-trusted-devices.md), which owns the behavior and the
Redis key layout. This page documents what the SPEC leaves implicit: the order of checks inside
the atomic scripts and the reply protocol the Java store parses. Source of truth:
`auth/store/impl/TrustedDeviceScripts.java`.

## Why Lua

Each operation reads one key to decide about another (the token index names its device), and a
parallel login from the same browser must never see a half-applied rotation. A script runs as a
single atomic step on the Redis node. Keys are built **inside** the script from prefixes passed
as arguments, so these scripts are valid on the single Redis node this service uses and would
need hash tags on a cluster.

## Scripts

| Script | Purpose | Reply |
|---|---|---|
| `TRIM` | Evict least-recently-used devices beyond the limit | evicted device ids, comma separated |
| `REGISTER` | Evict to make room, then store device, token index and ranking entry | evicted device ids, comma separated |
| `ROTATE` | Present a token and swap it for a new one | `R<previous json>`, `T<deviceId>`, `G`, `D<deviceId>`, `U` |
| `UNDO_ROTATE` | Put a rotated device back as it was | `1` restored, `0` nothing to do |
| `RENAME` | Change the label, `KEEPTTL` | device json, or empty string when missing |
| `DELETE` | Remove one device and its token index | `1` / `0` |
| `REVOKE_ALL` | Remove every device and stamp the revocation moment | removed ids, comma separated |

## `ROTATE` decision order

The order matters: an earlier branch wins and later ones are never evaluated.

1. **Token index missing.** Look at the rotated marker.
   - No marker, or the marker belongs to another user: `U`.
   - Marker younger than the grace window: `G` (parallel request that lost the race).
   - Otherwise: `T<deviceId>` (reuse of an already-rotated token, treated as theft by the caller).
2. **Index points at another user:** `U`.
3. **Device record gone:** delete the dangling index entry, `U`.
4. **Issued before the last mass revocation** (`tokenIssuedAt < revoked-at`): remove the device, `U`.
   A token issued in the very same millisecond as the revocation survives; the revocation removed
   every device that existed, so a survivor with that stamp was registered after it.
5. **Limit is 0 or the device fell out of the ranking:** remove it, `D<deviceId>`.
6. **Operating-system family differs** from the stored one: `U` (nothing is removed).
7. **Success:** replace the token hash, drop the old index, write the rotated marker
   (`userId:deviceId:rotatedAtMs`), write the new index, refresh the ranking score and TTLs,
   reply `R<previous json>`. The previous json lets the caller call `UNDO_ROTATE`.

## Reply prefixes in Java

`ROTATED = 'R'`, `REUSED = 'T'`, `GRACE = 'G'`, `DROPPED = 'D'`; anything else, including `U`, is
"unknown or invalid".

## Gotchas

- `UNDO_ROTATE` only acts while the device still holds the token it was given
  (`tokenHash == ARGV[6]`). A revocation or a newer rotation wins over an undo.
- `RENAME` stores an empty name as JSON `null` (`cjson.null`), not as an empty string.
- The rotated-marker prefix is `rotado:trusted_device:`, deliberately outside the `refresh:`
  namespace so refresh-token housekeeping never touches it.

# Privacy audit chains

Three tables record every privacy movement. They are immutable and hash-chained.

| Table | Records |
|---|---|
| `privacy_audit_entries` | Actions: creation, verification, decision, execution, template, calendar, floor and profile changes, holds, exports |
| `privacy_access_log` | Sensitive **reads** (request detail, inventory, preview, export download, sealed-identity reveal). A separate chain so reads never slow actions |
| `data_request_log` | The per-request timeline the person sees (what happened, when, with which role; never admin names) |

Entries hold only codes and counts. Free-text justifications are stored AES-GCM encrypted in
`privacy_audit_justifications`; the entry carries the id and the hash of the plaintext.

## Chains

There is one chain per `scope_key` (an organization id, or `PLATFORM`) and per table. `privacy_chain_heads` keeps
the last sequence and hash; `PrivacyChainWriter.append` locks the head row `FOR UPDATE`, so appends to one chain
are serialized and gap-free. It requires an active transaction (`Propagation.MANDATORY`): the entry, the state
change and the outbox event commit or roll back together.

Each entry stores `prev_hash` and `entry_hash`: SHA-256 over a canonical string of chain key, sequence, previous
hash, timestamp (fixed-width UTC) and the payload columns in a fixed order (`EntryHead`).
`PrivacyChainVerifier.verify` recomputes everything and reports the first broken sequence.

## Immutability

- `UPDATE` is always rejected by a trigger.
- `DELETE` is rejected unless the session variable `@privacy_chain_truncate` is 1. Only
  `PrivacyChainVerifier.truncatePrefix` sets it, to remove a prefix whose category C term has expired.
- `TRUNCATE` does not fire triggers; it is blocked because `privacy_chain_guard` (always empty) holds foreign keys
  to every chain table, and MySQL refuses to truncate a referenced table (error 1701).
- Truncation leaves a row in `privacy_chain_anchors` (the hash of the last removed entry; no personal data, no
  term). Verification of a truncated chain starts from that anchor.

The triggers are created by the application user, so MySQL needs `--log-bin-trust-function-creators=1` (compose
and every Testcontainers MySQL). Also revoke `DROP` on these tables from the application user.

## Reads and "My movements"

- Reads are audited too: opening a request detail, reading an identity (it needs a privacy elevation) and reading
  the audit itself leave an entry in `privacy_access_log`.
- `GET .../audit/mine` ("My movements") lists what the calling admin did; `GET .../audit/verify` recomputes the
  chains; `audit/paged` and `audit/access-log` list the chain of the scope with filters by actor and action.

## Who sees what

An organization admin sees all of the organization's chain. Requests filed by an organization admin are written to
the **platform** chain so colleagues do not learn that they asked (the other admins only see that a privacy
movement happened, without identity). Super admins see the platform chain and only metadata of organizations.
The person sees their own timeline.

## Tests

`PrivacyAuditChainIT`: chaining per scope, `UPDATE`, `DELETE` and `TRUNCATE` rejected on the three tables,
truncation with an anchor, and the session variable not leaking.

# Runbook: restoring users-service from a backup without bringing erased people back

An erasure is final. If the database is restored from a backup taken before an erasure, the person would reappear.
The erasure ledger prevents that: every entry is copied to the `users-privacy-ledger` bucket, and a restore applies
the ledger again.

## Before you restore

1. Confirm the ledger bucket is intact and reachable from the service (it is not part of the database backup; that
   is the point). `LedgerReplicationJob` copies new entries every minute, so the bucket is at most a minute behind.
2. Stop traffic to users-service.

## Restore

1. Restore the database from the backup.
2. Start users-service with `users.privacy.ledger.rehydrate-on-start=true` (it is on in `application-prod.properties`).
   Before the web server opens, `LedgerRehydrator` reads the bucket, puts back the ledger entries the database lacks
   (same ids, hashes and positions in the chain) and erases again every person that is back in the data: categories
   A and B removed, identity sealed and pseudonymized, no second ledger entry. The service **does not start** if the
   bucket cannot be read.
3. Check the log line `LEDGER_REHYDRATED reapplied=<n>`.

## If the service was already running

A platform administrator with `platform.privacy-restores.execute` and an authenticator app can run it on demand:

```
POST /api/users/platform/privacy/restores
{"confirmation": {"password": "...", "two_factor_code": "...", "typed_scope": "RESTORE"}}
```

The run is recorded in `privacy_restores` (status, who, when, how many people) and announced as `RESTORE_STARTED`,
`RESTORE_COMPLETED` or `RESTORE_FAILED`.

## Afterwards

- Verify the chains: `PrivacyChainVerifier` for the `LEDGER` chain of each organization must be intact.
- The other services keep their own copies of the erasures; ask each one to re-apply them (see EXPANSION-GUIDE, idempotent erasure).
- Retired student numbers come back for the people that are erased again (sealing retires the number); a number retired for someone the backup already lacks stays only if `retired_legajos` is in the backup.

## Things that are not recovered

- The sealed identity of a restored-and-erased person is sealed again from the restored data, with a new term.
- Exports older than 7 days are gone for good.

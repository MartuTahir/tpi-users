# Personal-data inventory of users-service

Source: `tpi-legal/legal-output/auditorias/datos/users.html` plus migrations `V210`-`V219` (for example
`organization_trusted_devices_audit`) and the privacy tables.

The machine-readable inventory is `src/main/resources/privacy/users-data-inventory.txt`, loaded by
`UsersDataInventory`. Each line is `table | data_key | purge path | personal columns | extra technical columns`;
`-` in `data_key` means the table holds no personal data. `InventoryCoverageIT` fails when:

- a table of the schema is missing from the inventory;
- a column of a personal table is neither personal nor technical;
- the inventory names a table or column that does not exist;
- a `data_key` is missing from `privacy_data_catalog`;
- a personal table with `deleted_at` has no purge path.

A new personal column therefore cannot reach production without a category: add it to the file and, if the
kind of data is new, to the catalog (a migration).

## Summary by data key

| Data key | Cat. | What |
|---|---|---|
| `users.identity` | C | Name, e-mail, student number (only its HMAC survives, in `retired_legajos`, retired **per organization**: the key is the organization plus the HMAC) |
| `users.credentials` | A | Password, TOTP, recovery and emergency codes |
| `users.linked_accounts` | A | Google and Git links, secondary e-mail |
| `users.profile` | A | Profile details, avatar, banner |
| `users.preferences` | A | Notification preferences |
| `users.permissions` | A | Pack assignments and grants |
| `users.sessions` | A | Sessions, trusted devices (Redis) |
| `users.activity` | B | First and last access |
| `users.login_history` | B (fixed 30 days) | Login history |
| `users.profile_history` | B | `user_profile_details_audit` |
| `users.signup_requests` | B | Whitelist, requests and invitations |
| `users.outbox` | B | Outbox payloads |
| `users.terms_acceptances` | C | T&C acceptances |
| `users.audit_trails` | C | `users_audit`, permission, support and organization audits, privacy chains |
| `users.data_requests` | C | Requests, items, contacts, tasks, justifications |
| `users.processed_events` | D | Idempotency ledger, no personal data |

The `*_audit` copies of category A data are deleted with it; the copies of C data end at the C term.

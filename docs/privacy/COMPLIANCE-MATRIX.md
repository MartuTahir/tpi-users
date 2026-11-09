# Compliance matrix (Ley 25.326 and Decreto 1558/01)

What the code of users-service does for each right, where, and which test pins it. It describes behavior, not
legal advice; the legal reasoning lives in tpi-legal. "Pending integration" marks what depends on other services.

| Provision | What users-service does | Test |
|---|---|---|
| Art. 14 access, 15 content | An approved ACCESS request builds a ZIP: cover page with the six points in the request language, `users.json`, one part per integrated service, `manifest.json` with sha256. The whole record, never limited by scope. No third-party data. Kept 7 days. Free. | `AccessExportIT` |
| Art. 14.4 who may ask | Person, legal representative, attorney; heirs only for ACCESS | `RequesterTypeIT` |
| Art. 14 / 16 deadlines | 10 calendar days (access), 5 business days (others) from the declared reception; overdue is a flag, never closes the request | `DeadlineCalculatorTest`, `DataRequestStateMachineTest` |
| Art. 16.1 rectification, update | Items stored encrypted, values never in events, services fetch by request id | `RectificationIT` |
| Art. 16.6 blocking while under review | `users.data_under_review_at` set while a rectification is open | `RectificationIT` |
| Art. 16.4 notice to assignees | Approving an erasure or a rectification opens an `EXTERNAL_RECIPIENT_NOTICE` task; the administrator registers that the recipients were told (`external-recipients-notified`); other services answer for their own data | `RequestOperationsIT` |
| Art. 16.5 / 16.7 erasure with legal block | Category A deleted at once, B dissociated then purged, C sealed until its term, D anonymized; holds block erasure | `UsersLocalErasureIT`, `RetentionHoldIT` |
| Art. 4 data quality, retention limits | Retention templates per institution with platform floors; sweep purges what passed its term | `RetentionTemplateIT`, `RetentionSweepIT` |
| Art. 9 security | Strong confirmation (password + second factor) on every action; TOTP for resolvers; AES-GCM for sealed identities and justifications; hash-chained audit and access logs; seal key required in prod | `PrivacyStrongConfirmationIT`, `PrivacyAuditTrailIT`, `ProdConfigurationGuardTest` |
| Evidence of identity or of a corrected value (Dec. 1558 art. 14) | Upload of a PDF, JPEG or PNG (checked by content, 5 MB, images re-encoded without EXIF), attached to the request and read by administrators only with a privacy elevation, logged; it goes with the sealed identity (category C) | `EvidenceIT` |
| Art. 17 / 19 rejection with grounds, free of charge | Rejection always carries the norm and the AAIP and habeas data remedies | `DataRequestLifecycleIT` |
| Objection, confidentiality, restriction (T&C cl. 3, 7, 12) | Seeded functions applied at once with strong confirmation; AI transfer starts off and has a single source of truth | `AiConsentIT` |
| Access control | Each namespace reaches only its own scope; org and platform permissions are checked on the effective permission, not on legacy roles | `PrivacyTenantIsolationIT`, `SealedIdentityRevealIT` |
| Sealed identity | Revealed only while its term is open, with cause, strong confirmation and typed id, audited, other admins notified | `SealedIdentityRevealIT` |
| Student number not reusable | HMAC kept per organization; registration and invitations refuse it | `LegajoUniquenessIT`, `RegistrationIT` |
| Erasure survives a restore | Ledger replicated to its own bucket; rehydrated before traffic and on demand | `LedgerRehydratorIT`, `RetentionSweepIT` |
| Mass erasure safeguards | Preview, two approvers, quarantine, daily limit, never the whole institution, one request per person | `DataBatchIT` |
| Inactive accounts | No erasure without a warning delivered (SENT) whose notice period ended with no sign-in | `InactivityIT` |
| Evidence of what was erased | Chained erasure ledger, final notice sent before the e-mail is anonymized | `UsersLocalErasureIT`, `PrivacyAuditChainIT` |

## Known gaps

- Objections to functions that are not seeded, and RESTRICTION requests, are filed and resolved but cannot be
  executed yet.
- Services other than users answer only once they are integrated; until then the person is told they are pending.
- The external-recipient task has no deadline of its own (it uses the request due date, not five business days).
- `login_history` keeps its own 30-day rule outside this module.

## Deviations from the plan

1. **Whole-institution batches are refused.** The plan (5.4, N-36) allows them with every active organization
   administrator (at least two), a double quarantine, the institution name typed and a prior notice to the members.
   Here a batch that covers every non-administrator of the organization is refused with
   `USERS_DATA_BATCH_INVALID_STATE` (`reason = WHOLE_INSTITUTION`). Closing an institution is left to a later step.
2. **Batch quarantine is 7 days by default** (`users.privacy.batches.quarantine-hours`, 168), the plan's value for
   batches; the 3-day cap applies to a person's own erasure. It is configurable per deployment, not per retention
   template yet.
3. **Two approvers are always required**, stricter than the plan's "from 10 people or when category C is touched"
   (erasure always touches category C). The creator may be one of the two.
4. **Objections to non-seeded functions and RESTRICTION cannot be executed yet** (they can be filed and resolved).
5. **The external-recipient notice task follows the request due date**, not its own five-business-day deadline.
6. **The privacy.events listeners are tested by invoking them directly**, as the other listener tests of this
   service do; there is no broker test (the test context has none).
7. **Platform sealed-identity reveal uses `platform.data-requests.execute`**, because the catalogue has no
   `platform.sealed-identity.reveal`.

# Bringing another service into the privacy flows

users-service orchestrates; every other service that stores personal data answers on `privacy.events`. A service
that is not integrated yet appears to the person as "pending integration" and does not block the erasure.

## Order

1. notifications (also answers `INACTIVITY_WARNING_DELIVERED`)
2. course
3. llm (the AI transfer consent is read from users)
4. community
5. accounting and market
6. roadmap
7. evaluation engines
8. backoffice
9. gateway and compose (topic, permissions, buckets, secrets), done once

A service is turned on by setting `integrated = TRUE` in `privacy_expected_services` once its checklist below is
done. Flipping it earlier makes every execution wait for an answer that never comes (and time out after three
resends).

## Checklist per service

1. **Catalog.** Declare its data in the catalog (`DATA_RETENTION_CATALOG_DECLARED` on `administration.events`):
   key, category A, B, C or D, trigger, action, term, purpose, source, recipients, legal basis.
2. **Erasure.** On `USER_ERASURE_REQUESTED` answer `USER_ERASURE_ACKNOWLEDGED`, apply the category rules and
   answer `USER_ERASURE_CONFIRMED` with `phase`, `status` and counts only. The same `execution_id` can arrive up
   to four times: be idempotent. Honor `scope_data_keys` when it is present. Answer `BLOCKED_BY_HOLD` while the
   person is under an active hold (`GET /internal/privacy/retention-holds/active`).
3. **Expiry.** At the end of category B and C terms purge and answer `phase = EXPIRY`.
4. **Holds.** On `RETENTION_HOLD_PLACED` stop every deletion of that person and answer
   `RETENTION_HOLD_ACKNOWLEDGED` with `hold_event = PLACED`. On `RETENTION_HOLD_RELEASED` resume. To ask for a hold
   emit `RETENTION_HOLD_REQUESTED`.
5. **Access.** On `DATA_ACCESS_REQUESTED` build one JSON document of the person's data (no third-party data:
   pseudonymize other users and teaching staff) and `PUT` it to the export-part endpoint.
6. **Rectification.** On `DATA_RECTIFICATION_REQUESTED` fetch the items by `request_id`, apply those whose
   `data_key` starts with the service name and answer `DATA_RECTIFIED` with a status per item.
7. **Objections.** On `PROCESSING_OBJECTION_REQUESTED` / `_LIFT_REQUESTED` apply the function and stop (or resume)
   that processing.
8. **Templates.** On `RETENTION_TEMPLATE_PUBLISHED` read the template
   (`GET /internal/privacy/retention-templates/{institutionId}/current`) and answer
   `RETENTION_TEMPLATE_APPLIED`.
9. **Scopes.** Ask the registry for `users.privacy-export.write`, `users.privacy-rectification.read`,
   `users.retention-holds.read` and `users.retention-templates.read`.
10. **Tests.** An erasure answer, a duplicate order, a blocked-by-hold answer and a restore (the same person
    erased again) at least.

## Once, in compose and the gateway

- `privacy.events` and `privacy.events.DLT` in `init-topics.sh`, after the Social and Notifications team approves.
- Buckets `users-privacy-exports` and `users-privacy-ledger`.
- Secrets `PRIVACY_SEAL_KEY` (base64, 32 bytes) and `PRIVACY_LEGAJO_PEPPER`; both are required in prod.
- MySQL started with `--log-bin-trust-function-creators=1` (the audit chains use triggers).
- Enable `users.privacy.events.publish-enabled` and `users.privacy.events.consume-enabled` together, once the topic
  exists.

# Privacy events (`privacy.events`)

Every event goes through the transactional outbox, in the same transaction as the change it announces
(`PrivacyEventPublisher`). While the topic is off they wait as `PENDING_PUBLICATION` and
`PrivacyPendingEventsJob` releases them in order. Payload keys are snake_case; no event carries a name, an
e-mail, a student number or the new value of a rectification.

Producer names are short service names (`course`, `notifications`, ...). Answers from an unexpected producer go to
the DLT.

## Published by users

| Event | When | Payload keys |
|---|---|---|
| `DATA_RIGHTS_REQUEST_RECEIVED`, `_IDENTITY_VERIFIED`, `_INFO_REQUESTED`, `_APPROVED`, `_REJECTED`, `_CANCELLED`, `_COMPLETED`, `_EXPIRED`, `_DEADLINE_WARNING` | Each step of a request | `request_id`, `request_number`, `user_id`, `type`, ... (see the starter fixtures) |
| `PRIVACY_TASK_ISSUED`, `_COMPLETED`, `_CANCELLED`, `_EXPIRED` | Admin tasks | `task_id`, `task_type`, `reference_id`, `scope_key` |
| `USER_ERASURE_REQUESTED` | Execution opened, and again (same `execution_id`) up to 3 times every 6 h | `execution_id`, `user_id`, `request_id`, `institution_id`, `scope_data_keys` |
| `DATA_ACCESS_REQUESTED`, `DATA_ACCESS_COMPLETED` | Access export opened / ZIP ready | `execution_id`, `user_id`, `request_id`, `institution_id` |
| `DATA_RECTIFICATION_REQUESTED`, `DATA_RECTIFICATION_COMPLETED` | Rectification executed / all services answered | `execution_id`, `request_id`, `user_id`, `institution_id` (values are fetched by `request_id`) |
| `RETENTION_HOLD_PLACED`, `RETENTION_HOLD_RELEASED` | Hold placed / released | `hold_id`, `user_id`, `institution_id`, `reason_code` |
| `RETENTION_HOLD_REQUEST_ACKNOWLEDGED`, `_COMPLETED`, `_REJECTED`, `_EXPIRED` | Life of a hold request raised by a service | `hold_request_id`, `user_id`, `institution_id` |
| `PROCESSING_OBJECTION_REQUESTED`, `PROCESSING_OBJECTION_LIFT_REQUESTED` | A person objects / lifts | `user_id`, `institution_id`, `function_code` |
| `AI_TRANSFER_CONSENT_GRANTED`, `AI_TRANSFER_CONSENT_REVOKED` | Consent changes | `user_id`, `institution_id` |
| `RETENTION_TEMPLATE_PUBLISHED` | A template is published | `template_id`, `version`, `institution_id` |
| `RETENTION_TEMPLATE_ROLLOUT_COMPLETED`, `_FAILED` | Every integrated service applied it / some stayed silent for 7 days | `template_id`, `institution_id`, `missing_services` |
| `RETENTION_SWEEP_STARTED`, `_COMPLETED`, `_FAILED` | Retention sweep | `sweep_id`, `counts` |
| `DATA_BATCH_ERASURE_REQUESTED`, `_PREVIEW_READY`, `_APPROVED`, `_QUARANTINE_STARTED`, `_EXECUTE_REQUESTED`, `_COMPLETED`, `_CANCELLED` | Life of an erasure batch | `batch_id`, `batch_number`, `institution_id` |
| `INACTIVITY_WARNING_ISSUED`, `_EXPIRED`, `_CANCELLED` | Life of an inactivity warning | `warning_id`, `user_id`, `institution_id`, `expires_at` |
| `RESTORE_STARTED`, `_COMPLETED`, `_FAILED` | Re-application of the ledger | `restore_id`, `reapplied` |
| `ACCOUNT_DEACTIVATED` (v1), `USER_UPSERTED` | On `users.events`, after the erasure; the upsert carries the pseudonym | unchanged |

## Read by users

| Event | From | Effect |
|---|---|---|
| `USER_ERASURE_ACKNOWLEDGED` | An expected service | Stored as phase `ACK`; no effect on the close |
| `USER_ERASURE_CONFIRMED` (`phase` EXECUTION or EXPIRY; `status` EXECUTED, PARTIAL, BLOCKED_BY_HOLD, NOT_APPLICABLE, ERROR, DRY_RUN; `counts`) | An expected service | Closes the execution when every expected service answered: COMPLETED, BLOCKED_BY_HOLD or ATTENTION |
| `RETENTION_HOLD_ACKNOWLEDGED` (`hold_id`, `hold_event` = PLACED) | An expected service | The hold becomes ACTIVE when all acknowledged |
| `RETENTION_HOLD_REQUESTED` (`user_id`, `reason_code`) | Any service | Opens a hold request and a `HOLD_REQUEST_REVIEW` task |
| `DATA_RECTIFIED` (`execution_id`, `status`, `items[]` with `item_id`, `status`) | An owner of the data | Updates the items; closes the request when every owner answered |
| `RETENTION_TEMPLATE_APPLIED` (`template_id`) | An integrated service | Counts for the rollout |
| `INACTIVITY_WARNING_DELIVERED` (`warning_id`, `delivery_status` SENT, BOUNCED or NO_EMAIL) | `notifications` only | Only SENT lets the warning expire |

Not read: `DATA_ACCESS_EXPORTED` (the part is uploaded through the internal endpoint, which already marks it
delivered).

## Internal endpoints (machine to machine)

| Endpoint | Scope |
|---|---|
| `PUT /internal/privacy/executions/{execution}/export-parts/{service}` | `users.privacy-export.write` |
| `GET /internal/privacy/rectifications/{requestId}` | `users.privacy-rectification.read` |
| `GET /internal/privacy/retention-holds/active` | `users.retention-holds.read` |
| `GET /internal/privacy/retention-templates/{institutionId}/current` | `users.retention-templates.read` |

The caller must be the service the data belongs to: its `X-Service-Id` is checked against the path and against
the services the execution expects.

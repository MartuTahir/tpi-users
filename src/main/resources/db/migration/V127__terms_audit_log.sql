-- A cancelled launch used to leave no trace in the history of the people who had accepted it early,
-- so the same version looked accepted again and again. CANCELLED says the early acceptance was voided.
ALTER TABLE terms_acceptances DROP CHECK chk_terms_acceptances_event_type;
ALTER TABLE terms_acceptances ADD CONSTRAINT chk_terms_acceptances_event_type
    CHECK (event_type IN ('ACCEPTED', 'REVOKED', 'CANCELLED'));

-- Audit of the terms of service: what admins did with versions (draft, edit, schedule, cancel, ...) and
-- what people did with their acceptance (accept, withdraw, reject, ...). Append-only: rows are written
-- once and never changed or removed, and nothing in the API can do either.
CREATE TABLE terms_audit_log (
    id                    CHAR(36)     NOT NULL PRIMARY KEY,
    occurred_at           DATETIME(6)  NOT NULL,
    action                VARCHAR(40)  NOT NULL,
    actor_type            VARCHAR(10)  NOT NULL,
    actor_user_id         CHAR(36)     NULL,
    target_user_id        CHAR(36)     NULL,
    version_id            CHAR(36)     NULL,
    version_code          VARCHAR(50)  NULL,
    details               VARCHAR(500) NULL,
    created_at            DATETIME(6)  NOT NULL,
    created_user          CHAR(36)     NULL,
    created_service       VARCHAR(100) NULL,
    created_trace_id      CHAR(32)     NULL,
    updated_at            DATETIME(6)  NOT NULL,
    last_updated_user     CHAR(36)     NULL,
    last_updated_service  VARCHAR(100) NULL,
    last_updated_trace_id CHAR(32)     NULL,
    deleted_at            DATETIME(6)  NULL,
    lock_version          BIGINT       NOT NULL DEFAULT 0,
    KEY idx_terms_audit_log_time (occurred_at),
    KEY idx_terms_audit_log_action_time (action, occurred_at),
    KEY idx_terms_audit_log_version (version_code, occurred_at),
    KEY idx_terms_audit_log_target (target_user_id, occurred_at),
    KEY idx_terms_audit_log_actor (actor_user_id, occurred_at),
    CONSTRAINT chk_terms_audit_log_actor_type CHECK (actor_type IN ('ADMIN', 'USER', 'SYSTEM')),
    CONSTRAINT chk_terms_audit_log_action CHECK (action IN (
        'VERSION_DRAFT_CREATED', 'VERSION_DRAFT_EDITED', 'VERSION_DRAFT_DELETED', 'VERSION_SCHEDULED',
        'VERSION_SCHEDULE_CANCELLED', 'VERSION_ACTIVATED', 'VERSION_RETIRED',
        'ACCEPTED', 'ACCEPTED_EARLY', 'REVOKED', 'EARLY_ACCEPTANCE_WITHDRAWN', 'EARLY_ACCEPTANCE_VOIDED',
        'REJECTED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

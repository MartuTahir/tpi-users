-- Data-subject requests (ARCO). scope_key is the organization id of the requester, or PLATFORM for
-- platform accounts. resolution_tier is fixed at creation. At most one open request per (user, type).
CREATE TABLE data_requests (
    id                    CHAR(36)     NOT NULL PRIMARY KEY,
    number                VARCHAR(20)  NOT NULL,
    scope_key             VARCHAR(36)  NOT NULL,
    organization_id       CHAR(36)     NULL,
    user_id               CHAR(36)     NOT NULL,
    type                  VARCHAR(20)  NOT NULL,
    status                VARCHAR(20)  NOT NULL,
    locale                CHAR(2)      NOT NULL,
    requester_type        VARCHAR(24)  NOT NULL,
    channel               VARCHAR(24)  NOT NULL,
    intake_by             CHAR(36)     NULL,
    declared_received_at  DATETIME(6)  NOT NULL,
    loaded_at             DATETIME(6)  NOT NULL,
    response_channel      VARCHAR(24)  NOT NULL,
    resolution_tier       VARCHAR(16)  NOT NULL,
    tier_reason           VARCHAR(40)  NULL,
    due_at                DATETIME(6)  NOT NULL,
    warning_at            DATETIME(6)  NOT NULL,
    overdue               BOOLEAN      NOT NULL DEFAULT FALSE,
    warned_at             DATETIME(6)  NULL,
    scope_data_keys       VARCHAR(1000) NULL,
    reason_justification_id CHAR(36)   NULL,
    identity_verified_at  DATETIME(6)  NULL,
    identity_verified_by  CHAR(36)     NULL,
    identity_method       VARCHAR(24)  NULL,
    decision              VARCHAR(20)  NULL,
    decision_norm         VARCHAR(255) NULL,
    decision_justification_id CHAR(36) NULL,
    decided_by            CHAR(36)     NULL,
    decided_at            DATETIME(6)  NULL,
    proposed_decision     VARCHAR(20)  NULL,
    applied_terms         VARCHAR(4000) NULL,
    closed_at             DATETIME(6)  NULL,
    open_key              VARCHAR(80) AS (IF(status IN ('INFORMED', 'REJECTED', 'FAILED', 'CANCELLED'),
                                              NULL, CONCAT(user_id, ':', type))) STORED,
    version               BIGINT       NOT NULL DEFAULT 0,
    created_at            DATETIME(6)  NOT NULL,
    updated_at            DATETIME(6)  NOT NULL,
    UNIQUE KEY uq_data_requests_number (number),
    UNIQUE KEY uq_data_requests_open (open_key),
    KEY idx_data_requests_inbox (scope_key, resolution_tier, status, due_at),
    KEY idx_data_requests_user (user_id, created_at),
    KEY idx_data_requests_deadline (overdue, warning_at, due_at),
    CONSTRAINT chk_data_requests_locale CHECK (locale IN ('es', 'en', 'pt'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Sequence for the DR-YYYY-NNNNNN number.
CREATE TABLE data_request_sequences (
    year       INT    NOT NULL PRIMARY KEY,
    last_number BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Rectification items: the new values are encrypted (category C) and never travel in events.
CREATE TABLE data_request_items (
    id              CHAR(36)       NOT NULL PRIMARY KEY,
    data_request_id CHAR(36)       NOT NULL,
    data_key        VARCHAR(80)    NOT NULL,
    field_name      VARCHAR(80)    NOT NULL,
    new_value_enc   VARBINARY(2048) NULL,
    nonce           VARBINARY(16)  NULL,
    key_version     INT            NULL,
    evidence_ref    VARCHAR(255)   NULL,
    status          VARCHAR(16)    NOT NULL,
    created_at      DATETIME(6)    NOT NULL,
    KEY idx_data_request_items_request (data_request_id),
    CONSTRAINT fk_data_request_items_request FOREIGN KEY (data_request_id) REFERENCES data_requests (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Contact left by a requester who has no account (or cannot sign in); encrypted (category C).
CREATE TABLE data_request_contacts (
    data_request_id CHAR(36)       NOT NULL PRIMARY KEY,
    contact_enc     VARBINARY(1024) NOT NULL,
    nonce           VARBINARY(16)  NOT NULL,
    key_version     INT            NOT NULL,
    created_at      DATETIME(6)    NOT NULL,
    CONSTRAINT fk_data_request_contacts_request FOREIGN KEY (data_request_id) REFERENCES data_requests (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Admin tasks ("My pending items"). recipients are computed by ResolverPolicy; one row per task, one per recipient.
CREATE TABLE privacy_admin_tasks (
    id            CHAR(36)    NOT NULL PRIMARY KEY,
    scope_key     VARCHAR(36) NOT NULL,
    task_type     VARCHAR(32) NOT NULL,
    reference_id  CHAR(36)    NOT NULL,
    resolver_tier VARCHAR(16) NOT NULL,
    status        VARCHAR(16) NOT NULL,
    urgent        BOOLEAN     NOT NULL DEFAULT FALSE,
    due_at        DATETIME(6) NULL,
    completed_by  CHAR(36)    NULL,
    created_at    DATETIME(6) NOT NULL,
    closed_at     DATETIME(6) NULL,
    KEY idx_privacy_tasks_scope (scope_key, status, created_at),
    KEY idx_privacy_tasks_reference (reference_id, task_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE privacy_admin_task_recipients (
    task_id  CHAR(36) NOT NULL,
    user_id  CHAR(36) NOT NULL,
    PRIMARY KEY (task_id, user_id),
    KEY idx_privacy_task_recipient_user (user_id),
    CONSTRAINT fk_privacy_task_recipient_task FOREIGN KEY (task_id) REFERENCES privacy_admin_tasks (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- A legajo is never reused inside its organization: only its HMAC is kept, with no deadline (pending legal
-- validation). Legajos are unique per organization (V160), so the key is (scope_key, legajo_hmac): retiring
-- 12345 in one organization does not block 12345 in another. scope_key is the organization id or PLATFORM.
CREATE TABLE retired_legajos (
    legajo_hmac CHAR(64)    NOT NULL,
    scope_key   VARCHAR(36) NOT NULL,
    retired_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (scope_key, legajo_hmac)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- users / users_audit: anonymization marker and the "data under review" flag (art. 16.6 blocking).
ALTER TABLE users
    ADD COLUMN anonymized_at DATETIME(6) NULL,
    ADD COLUMN data_under_review_at DATETIME(6) NULL;
ALTER TABLE users_audit
    ADD COLUMN anonymized_at DATETIME(6) NULL,
    ADD COLUMN data_under_review_at DATETIME(6) NULL;

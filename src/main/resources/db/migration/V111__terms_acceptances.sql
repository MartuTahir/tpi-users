-- DEC-T13 - an append-only event log (ACCEPTED | REVOKED), never a
-- "last acceptance" row that gets overwritten. Same shape as login_history:
-- full audit columns for consistency, but no *_audit table because a row
-- never changes after it is written.
CREATE TABLE terms_acceptances (
    id                    CHAR(36)     NOT NULL PRIMARY KEY,
    user_id               CHAR(36)     NOT NULL,
    version_code          VARCHAR(50)  NOT NULL,
    event_type            VARCHAR(20)  NOT NULL,
    occurred_at           DATETIME(6)  NOT NULL,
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
    -- Serves the paginated "latest first" read of one user's own history (DEC-T14).
    KEY idx_terms_acceptances_user_time (user_id, occurred_at),
    CONSTRAINT chk_terms_acceptances_event_type CHECK (event_type IN ('ACCEPTED', 'REVOKED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

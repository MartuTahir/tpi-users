-- Retention hold requests raised by other services (RETENTION_HOLD_REQUESTED). An administrator accepts
-- (which places a hold), rejects, or the request expires.
CREATE TABLE retention_hold_requests (
    id              CHAR(36)    NOT NULL PRIMARY KEY,
    service         VARCHAR(40) NOT NULL,
    source_event_id CHAR(36)    NOT NULL,
    user_id         CHAR(36)    NOT NULL,
    scope_key       VARCHAR(36) NOT NULL,
    reason_code     VARCHAR(40) NOT NULL,
    status          VARCHAR(16) NOT NULL,
    hold_id         CHAR(36)    NULL,
    requested_at    DATETIME(6) NOT NULL,
    expires_at      DATETIME(6) NOT NULL,
    decided_by      CHAR(36)    NULL,
    decided_at      DATETIME(6) NULL,
    UNIQUE KEY uq_retention_hold_requests_event (source_event_id),
    KEY idx_retention_hold_requests_scope (scope_key, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

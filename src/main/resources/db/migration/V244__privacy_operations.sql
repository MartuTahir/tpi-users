-- Expected services get their flows and response timeout; admin justifications for answers that are not
-- EXECUTED; follow-up steps of a request (external recipients notified, official-channel delivery).
ALTER TABLE privacy_expected_services
    ADD COLUMN flows VARCHAR(200) NOT NULL DEFAULT 'ERASURE,ACCESS,RECTIFICATION,HOLD,OBJECTION',
    ADD COLUMN response_timeout_hours INT NOT NULL DEFAULT 6;

CREATE TABLE execution_response_justifications (
    execution_id CHAR(36)    NOT NULL,
    service      VARCHAR(40) NOT NULL,
    phase        VARCHAR(16) NOT NULL,
    code         VARCHAR(40) NOT NULL,
    note_id      CHAR(36)    NULL,
    actor_id     CHAR(36)    NOT NULL,
    created_at   DATETIME(6) NOT NULL,
    PRIMARY KEY (execution_id, service, phase)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE data_request_followups (
    data_request_id CHAR(36)    NOT NULL,
    kind            VARCHAR(32) NOT NULL,
    done_by         CHAR(36)    NOT NULL,
    done_at         DATETIME(6) NOT NULL,
    note_id         CHAR(36)    NULL,
    PRIMARY KEY (data_request_id, kind)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Events held while users.privacy.events.publish-enabled is false (topic not approved yet).
-- They move to the outbox, in order, when the flag turns on: none is lost.
CREATE TABLE privacy_pending_events (
    id            CHAR(36)     NOT NULL PRIMARY KEY,
    event_type    VARCHAR(64)  NOT NULL,
    message_key   VARCHAR(80)  NOT NULL,
    aggregate_id  CHAR(36)     NOT NULL,
    organization_id CHAR(36)   NULL,
    payload       TEXT         NOT NULL,
    status        VARCHAR(24)  NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    released_at   DATETIME(6)  NULL,
    KEY idx_privacy_pending_status (status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Privacy elevation: a fresh password + second factor that lets one session read sensitive data for a short
-- time (users.privacy.elevation-minutes, default 10). Tied to the session; every read is still logged.
CREATE TABLE privacy_elevations (
    user_id    CHAR(36)    NOT NULL,
    session_id VARCHAR(80) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id, session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Second approver of a retention template that needs one (category C below the recommended term).
ALTER TABLE retention_templates
    ADD COLUMN created_justification_id CHAR(36) NULL;

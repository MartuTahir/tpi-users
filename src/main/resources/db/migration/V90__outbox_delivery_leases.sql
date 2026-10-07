-- Append IN_PROGRESS to preserve existing ENUM ordinals; FAILED remains legacy/recoverable.
ALTER TABLE outbox_events
    MODIFY COLUMN status ENUM('PENDING', 'PUBLISHED', 'FAILED', 'IN_PROGRESS') NOT NULL,
    ADD COLUMN lease_token CHAR(36) NULL AFTER next_attempt_at,
    ADD COLUMN lease_until DATETIME(6) NULL AFTER lease_token;

-- Redrive historical failures without changing identity, contracts or attempt counts.
-- The claim query also handles FAILED rows left by an older worker during rollout.
UPDATE outbox_events
SET status = 'PENDING', next_attempt_at = NULL
WHERE status = 'FAILED';

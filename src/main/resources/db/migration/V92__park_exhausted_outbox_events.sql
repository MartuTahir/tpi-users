-- Append PARKED so existing MySQL ENUM ordinals remain stable, and remember when
-- the first failure happened so retryable failures can be parked once the retry
-- window closes.
ALTER TABLE outbox_events
    MODIFY COLUMN status ENUM('PENDING', 'PUBLISHED', 'FAILED', 'IN_PROGRESS', 'PARKED') NOT NULL,
    ADD COLUMN first_failed_at DATETIME(6) NULL AFTER attempts;

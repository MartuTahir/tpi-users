-- Append PARKED so existing MySQL ENUM ordinals remain stable.
ALTER TABLE outbox_events
    MODIFY COLUMN status ENUM('PENDING', 'PUBLISHED', 'FAILED', 'IN_PROGRESS', 'PARKED') NOT NULL;

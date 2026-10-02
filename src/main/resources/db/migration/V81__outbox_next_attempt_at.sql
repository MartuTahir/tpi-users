-- A failed outbox row stays PENDING. next_attempt_at tells every poller to
-- leave it alone until the retry is due, so the rows behind it can publish.
-- NULL means the row is due now. Existing rows stay claimable.
ALTER TABLE outbox_events
    ADD COLUMN next_attempt_at DATETIME(6) NULL AFTER attempts;

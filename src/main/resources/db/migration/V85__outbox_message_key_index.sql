-- The poller only claims the oldest PENDING row of each message_key, so every
-- candidate row looks up older PENDING rows of its key.
ALTER TABLE outbox_events
    ADD KEY idx_outbox_key_status_created (message_key, status, created_at);

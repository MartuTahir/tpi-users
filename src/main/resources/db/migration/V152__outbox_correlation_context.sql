ALTER TABLE outbox_events
    ADD COLUMN traceparent VARCHAR(128) NULL AFTER payload,
    ADD COLUMN request_id VARCHAR(64) NULL AFTER traceparent;

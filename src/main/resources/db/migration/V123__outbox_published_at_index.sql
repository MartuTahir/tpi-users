-- #9813 - serves the outbox purge predicate:
--   WHERE status = 'PUBLISHED' AND published_at < :cutoff ORDER BY published_at LIMIT :limit
-- V40 moved idx_outbox_pending to (status, created_at), which cannot serve a range on
-- published_at, so without this index every purge batch would scan all published rows.
ALTER TABLE outbox_events
    ADD KEY idx_outbox_status_published (status, published_at);

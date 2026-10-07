# Redrive a parked outbox event

An event is parked after `users.outbox.max-attempts` Kafka failures. Parked rows
are excluded from delivery and no longer block later events with the same
message key. Review the row and correct the underlying broker, topic, or payload
problem before redriving it.

Inspect the event without selecting its payload into shell history or logs:

```sql
SELECT outbox_id, event_id, destination_topic, message_key, status, attempts,
       created_at
FROM outbox_events
WHERE status = 'PARKED'
ORDER BY created_at, outbox_id;
```

After correcting the cause, explicitly redrive the selected row:

```sql
UPDATE outbox_events
SET status = 'PENDING', next_attempt_at = NULL, attempts = 0
WHERE outbox_id = '<outbox-id>' AND status = 'PARKED';
```

Resetting `attempts` gives the event a fresh configured retry budget. If the
attempt count is retained instead, the next Kafka failure will park it again
immediately. Verify the update affected exactly one row and monitor the
`OUTBOX_EVENT_PARKED` and `OUTBOX_PUBLISH_FAILED` logs after redrive.

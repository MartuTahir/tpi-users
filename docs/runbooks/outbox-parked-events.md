# Redrive parked outbox events

An event is parked when the poller stops delivering it automatically. There are
two cases:

- **Terminal failure**: Kafka will never accept the record as stored, for
  example a serialization error, a record larger than the topic's
  `max.message.bytes`, an unknown topic, or an authorization failure. The event
  parks on its first failure.
- **Retry window exhausted**: a connectivity or timeout failure persisted longer
  than `users.outbox.retry-window` (default `PT24H`), measured from the first
  failure stored in `first_failed_at`.

A broker or network outage shorter than the retry window is **not** a parking
case: those events keep their `PENDING` status, retry with capped backoff, and
are delivered on their own once the broker returns. Only an outage longer than
the window parks the backlog, and that backlog needs the bulk redrive below.

Parked rows are excluded from delivery and no longer block later events with the
same `message_key`. Those later events may already have been delivered, so a
redriven event can reach consumers **after** its successors: decide whether the
consumers tolerate that before redriving. Order still holds among the rows that
are pending at the same time, because the claim query serves the oldest row of
each key first.

Parking is observable: the `OUTBOX_EVENT_PARKED` ERROR log carries `eventId`,
topic, attempts, `firstFailedAt` and the reason, and each parking increments the
`users_outbox_events_parked_total` Prometheus counter.

## Inspect

Inspect without selecting payloads into shell history or logs:

```sql
SELECT outbox_id, event_id, destination_topic, message_key, status, attempts,
       first_failed_at, next_attempt_at, created_at
FROM outbox_events
WHERE status = 'PARKED'
ORDER BY destination_topic, message_key, created_at, outbox_id;
```

Count the backlog per topic for triage:

```sql
SELECT destination_topic, COUNT(*) AS parked
FROM outbox_events
WHERE status = 'PARKED'
GROUP BY destination_topic
ORDER BY parked DESC;
```

## Redrive one event

After correcting the cause, redrive a single selected row:

```sql
UPDATE outbox_events
SET status = 'PENDING', next_attempt_at = NULL, attempts = 0, first_failed_at = NULL
WHERE outbox_id = '<outbox-id>' AND status = 'PARKED';
```

## Redrive a backlog in order

After correcting the cause for a whole topic or key (topic created, ACL fixed,
payload limit raised), redrive the parked rows. Keep the `ORDER BY` so the rows
are touched oldest-first per key; the claim query also serves them oldest-first:

```sql
UPDATE outbox_events
SET status = 'PENDING', next_attempt_at = NULL, attempts = 0, first_failed_at = NULL
WHERE status = 'PARKED' AND destination_topic = '<topic>'
ORDER BY created_at, outbox_id;
```

Add `AND message_key = '<key>'` to redrive a single key at a time.

Resetting `attempts` and `first_failed_at` gives each redriven event a fresh
retry budget and window. If the count and instant are kept instead, the next
failure parks a terminal event again at once, and a retryable one at the old
window. Verify the update affected the expected number of rows and monitor the
`OUTBOX_EVENT_PARKED` and `OUTBOX_PUBLISH_FAILED` logs and the
`users_outbox_events_parked_total` counter after the redrive.

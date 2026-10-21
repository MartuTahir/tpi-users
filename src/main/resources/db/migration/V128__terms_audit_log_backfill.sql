-- The audit starts with what people had already done: their acceptances and withdrawals, taken from
-- their own histories, so admins do not open an empty log. `details = 'backfill'` marks them as read
-- back from before the audit existed. What admins did with versions before this is not in any log.
INSERT INTO terms_audit_log (id, occurred_at, action, actor_type, actor_user_id, target_user_id,
                             version_code, details, created_at, updated_at, lock_version)
SELECT UUID(), a.occurred_at, a.event_type, 'USER', a.user_id, a.user_id,
       a.version_code, 'backfill', a.created_at, a.created_at, 0
FROM terms_acceptances a
WHERE a.deleted_at IS NULL
  AND a.event_type IN ('ACCEPTED', 'REVOKED');

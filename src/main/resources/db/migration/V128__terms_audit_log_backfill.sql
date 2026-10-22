-- The audit starts with what people had already done: their acceptances and withdrawals, taken from
-- their own histories, so admins do not open an empty log. `details = 'backfill'` marks them as read
-- back from before the audit existed. What admins did with versions before this is not in any log.
INSERT INTO terms_audit_log (id, occurred_at, action, actor_type, actor_user_id, target_user_id,
                             version_code, details, created_at, updated_at, lock_version)
SELECT UUID(), a.occurred_at,
       CASE
           WHEN v.id IS NOT NULL AND v.effective_from IS NOT NULL AND a.occurred_at < v.effective_from
               THEN IF(a.event_type = 'ACCEPTED', 'ACCEPTED_EARLY', 'EARLY_ACCEPTANCE_WITHDRAWN')
           ELSE a.event_type
       END, 'USER', a.user_id, a.user_id,
       a.version_code, 'backfill', a.created_at, a.created_at, 0
FROM terms_acceptances a
LEFT JOIN terms_versions v ON v.version_code = a.version_code AND v.deleted_at IS NULL
WHERE a.deleted_at IS NULL
  AND a.event_type IN ('ACCEPTED', 'REVOKED');

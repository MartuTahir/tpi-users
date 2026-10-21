-- #9814 - instant the PENDING_COURSE reconciler stopped re-checking the account
-- against the Courses roster: its invitation code expired from Redis or its
-- attempts ran out. NULL means it is still re-checked. The account stays
-- PENDING_COURSE and STUDENT_ENROLLED still activates it.
-- users_audit must carry the real column: the audit listener copies every
-- mapped field, and the next update of a user fails if one is missing.
ALTER TABLE users
    ADD COLUMN reconcile_given_up_at DATETIME(6) NULL AFTER password_changed_at;

ALTER TABLE users_audit
    ADD COLUMN reconcile_given_up_at DATETIME(6) NULL AFTER password_changed_at;

-- Serves the reconciler's cursor query:
--   WHERE role = ? AND account_status = ? AND deleted_at IS NULL
--     AND reconcile_given_up_at IS NULL AND (created_at, id) > (?, ?)
--   ORDER BY created_at, id
-- The equality and IS NULL columns come first, so the cursor range and the
-- ordering are both read from the index instead of filesorting the table.
ALTER TABLE users
    ADD KEY idx_users_reconcile_scan (role, account_status, deleted_at, reconcile_given_up_at, created_at, id);

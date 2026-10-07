-- Issue #101 - instant of the last password change (user change or reset).
-- NULL means the password was never changed since the account was created.
-- Existing rows are deliberately left NULL: the date cannot be reconstructed.
ALTER TABLE users
    ADD COLUMN password_changed_at DATETIME(6) NULL AFTER must_change_password;

ALTER TABLE users_audit
    ADD COLUMN password_changed_at DATETIME(6) NULL AFTER must_change_password;

ALTER TABLE support_grant_audit
    DROP CHECK chk_support_grant_audit_action,
    MODIFY COLUMN support_grant_id CHAR(36) NULL,
    ADD CONSTRAINT chk_support_grant_audit_action
        CHECK (action IN ('CREATED', 'USED', 'REVOKED', 'CHECKED', 'DENIED'));

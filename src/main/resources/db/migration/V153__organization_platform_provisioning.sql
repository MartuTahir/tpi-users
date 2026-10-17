ALTER TABLE organizations
    ADD COLUMN initial_admin_invitation_id CHAR(36) NULL;

CREATE UNIQUE INDEX uk_organizations_initial_admin_invitation
    ON organizations (initial_admin_invitation_id);

ALTER TABLE organizations
    ADD CONSTRAINT fk_organizations_initial_admin_invitation
        FOREIGN KEY (initial_admin_invitation_id) REFERENCES staff_invitations (id);

CREATE TABLE organization_management_audit (
    id CHAR(36) NOT NULL,
    organization_id CHAR(36) NOT NULL,
    actor_user_id CHAR(36) NOT NULL,
    action VARCHAR(32) NOT NULL,
    target_email VARCHAR(255) NULL,
    trace_id VARCHAR(32) NULL,
    request_id VARCHAR(64) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_organization_management_audit_org_time (organization_id, created_at),
    KEY idx_organization_management_audit_actor_time (actor_user_id, created_at),
    CONSTRAINT fk_organization_management_audit_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id),
    CONSTRAINT fk_organization_management_audit_actor
        FOREIGN KEY (actor_user_id) REFERENCES users (id),
    CONSTRAINT chk_organization_management_audit_action
        CHECK (action IN ('ORGANIZATION_CREATED', 'INITIAL_ADMIN_INVITED', 'SUSPENDED', 'REACTIVATED'))
);

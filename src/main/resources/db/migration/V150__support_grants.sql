CREATE TABLE support_grants (
    id                    CHAR(36)     NOT NULL PRIMARY KEY,
    platform_user_id      CHAR(36)     NOT NULL,
    organization_id       CHAR(36)     NOT NULL,
    reason                VARCHAR(1000) NOT NULL,
    created_by_user_id    CHAR(36)     NOT NULL,
    created_at            DATETIME(6)  NOT NULL,
    expires_at            DATETIME(6)  NOT NULL,
    revoked_by_user_id    CHAR(36)     NULL,
    revoked_at            DATETIME(6)  NULL,
    support_session_id    CHAR(36)     NULL,
    support_session_until DATETIME(6)  NULL,
    KEY idx_support_grants_person_org (platform_user_id, organization_id, expires_at),
    CONSTRAINT fk_support_grants_platform_user FOREIGN KEY (platform_user_id) REFERENCES users (id),
    CONSTRAINT fk_support_grants_created_by FOREIGN KEY (created_by_user_id) REFERENCES users (id),
    CONSTRAINT fk_support_grants_revoked_by FOREIGN KEY (revoked_by_user_id) REFERENCES users (id),
    CONSTRAINT fk_support_grants_organization FOREIGN KEY (organization_id) REFERENCES organizations (id),
    CONSTRAINT chk_support_grant_reason CHECK (CHAR_LENGTH(TRIM(reason)) > 0),
    CONSTRAINT chk_support_grant_expiry CHECK (expires_at > created_at),
    CONSTRAINT chk_support_grant_session CHECK (
        (support_session_id IS NULL AND support_session_until IS NULL)
        OR (support_session_id IS NOT NULL AND support_session_until IS NOT NULL)
    ),
    CONSTRAINT chk_support_grant_revocation CHECK (
        (revoked_by_user_id IS NULL AND revoked_at IS NULL)
        OR (revoked_by_user_id IS NOT NULL AND revoked_at IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

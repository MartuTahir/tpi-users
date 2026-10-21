-- What each account was given: packs, and permissions added or denied one by one.
CREATE TABLE user_pack_assignments (
    user_id             CHAR(36)    NOT NULL,
    pack_id             CHAR(36)    NOT NULL,
    assigned_by_user_id CHAR(36)    NULL,
    assigned_at         DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id, pack_id),
    KEY idx_user_pack_assignments_pack (pack_id),
    CONSTRAINT fk_user_pack_assignments_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_user_pack_assignments_pack FOREIGN KEY (pack_id) REFERENCES permission_packs (id),
    CONSTRAINT fk_user_pack_assignments_actor FOREIGN KEY (assigned_by_user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- One row per account and permission: it is either added (ALLOW) or denied (DENY). A denial always wins.
CREATE TABLE user_permission_grants (
    user_id            CHAR(36)     NOT NULL,
    permission_code    VARCHAR(120) NOT NULL,
    effect             VARCHAR(5)   NOT NULL,
    created_by_user_id CHAR(36)     NULL,
    created_at         DATETIME(6)  NOT NULL,
    PRIMARY KEY (user_id, permission_code),
    CONSTRAINT fk_user_permission_grants_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_user_permission_grants_actor FOREIGN KEY (created_by_user_id) REFERENCES users (id),
    CONSTRAINT chk_user_permission_grants_effect CHECK (effect IN ('ALLOW', 'DENY')),
    CONSTRAINT chk_user_permission_grants_code CHECK (
        permission_code REGEXP '^[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Per-account version of the effective result: it advances whenever that result changes.
CREATE TABLE account_access_versions (
    user_id    CHAR(36)    NOT NULL PRIMARY KEY,
    version    BIGINT      NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_account_access_versions_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_account_access_versions_version CHECK (version >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

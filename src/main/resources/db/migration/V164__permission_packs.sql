-- Permission packs. A SYSTEM pack is one row shared by every organization (organization_id NULL);
-- a CUSTOM pack belongs to one organization and may be a copy of another pack.
CREATE TABLE permission_packs (
    id                  CHAR(36)     NOT NULL PRIMARY KEY,
    organization_id     CHAR(36)     NULL,
    pack_key            VARCHAR(60)  NOT NULL,
    name                VARCHAR(120) NOT NULL,
    description         VARCHAR(500) NULL,
    kind                VARCHAR(10)  NOT NULL,
    holder_kind         VARCHAR(12)  NOT NULL,
    copied_from_pack_id CHAR(36)     NULL,
    created_by_user_id  CHAR(36)     NULL,
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    deleted_at          DATETIME(6)  NULL,
    scope_key           CHAR(36) GENERATED ALWAYS AS
        (COALESCE(organization_id, '00000000-0000-0000-0000-000000000000')) STORED,
    active_key          VARCHAR(60) GENERATED ALWAYS AS
        (IF(deleted_at IS NULL, pack_key, NULL)) STORED,
    UNIQUE KEY uq_permission_packs_active_key (scope_key, active_key),
    KEY idx_permission_packs_organization (organization_id),
    CONSTRAINT fk_permission_packs_organization FOREIGN KEY (organization_id) REFERENCES organizations (id),
    CONSTRAINT fk_permission_packs_copy FOREIGN KEY (copied_from_pack_id) REFERENCES permission_packs (id),
    CONSTRAINT fk_permission_packs_creator FOREIGN KEY (created_by_user_id) REFERENCES users (id),
    CONSTRAINT chk_permission_packs_kind CHECK (
        (kind = 'SYSTEM' AND organization_id IS NULL) OR (kind = 'CUSTOM' AND organization_id IS NOT NULL)),
    CONSTRAINT chk_permission_packs_holder CHECK (holder_kind IN ('ORGANIZATION', 'PLATFORM')),
    CONSTRAINT chk_permission_packs_key CHECK (pack_key REGEXP '^[A-Za-z0-9][A-Za-z0-9_-]{1,59}$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE permission_pack_items (
    pack_id         CHAR(36)     NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (pack_id, permission_code),
    KEY idx_permission_pack_items_code (permission_code),
    CONSTRAINT fk_permission_pack_items_pack FOREIGN KEY (pack_id) REFERENCES permission_packs (id),
    CONSTRAINT chk_permission_pack_items_code CHECK (
        permission_code REGEXP '^[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

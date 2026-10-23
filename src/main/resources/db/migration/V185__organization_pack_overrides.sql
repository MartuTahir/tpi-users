-- Per-organization override of a SYSTEM pack. The system pack row stays shared and factory-owned;
-- an override replaces its permission set for the holders of ONE organization only.
CREATE TABLE organization_pack_overrides (
    id                 CHAR(36)    NOT NULL PRIMARY KEY,
    organization_id    CHAR(36)    NOT NULL,
    pack_id            CHAR(36)    NOT NULL,
    updated_by_user_id CHAR(36)    NULL,
    created_at         DATETIME(6) NOT NULL,
    updated_at         DATETIME(6) NOT NULL,
    UNIQUE KEY uq_organization_pack_overrides (organization_id, pack_id),
    CONSTRAINT fk_organization_pack_overrides_organization FOREIGN KEY (organization_id)
        REFERENCES organizations (id),
    CONSTRAINT fk_organization_pack_overrides_pack FOREIGN KEY (pack_id) REFERENCES permission_packs (id),
    CONSTRAINT fk_organization_pack_overrides_actor FOREIGN KEY (updated_by_user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE organization_pack_override_items (
    override_id     CHAR(36)     NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    PRIMARY KEY (override_id, permission_code),
    CONSTRAINT fk_organization_pack_override_items_override FOREIGN KEY (override_id)
        REFERENCES organization_pack_overrides (id) ON DELETE CASCADE,
    CONSTRAINT chk_organization_pack_override_items_code CHECK (
        permission_code REGEXP '^[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

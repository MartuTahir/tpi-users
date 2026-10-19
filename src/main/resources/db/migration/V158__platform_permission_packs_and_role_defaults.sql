ALTER TABLE permission_packs
    ADD COLUMN default_for_role VARCHAR(32) NULL AFTER holder_kind,
    DROP CHECK chk_permission_packs_kind,
    ADD CONSTRAINT chk_permission_packs_kind CHECK (
        (kind = 'SYSTEM' AND organization_id IS NULL)
        OR (kind = 'CUSTOM' AND holder_kind = 'ORGANIZATION' AND organization_id IS NOT NULL)
        OR (kind = 'CUSTOM' AND holder_kind = 'PLATFORM' AND organization_id IS NULL)
    ),
    ADD CONSTRAINT chk_permission_packs_default_role CHECK (
        default_for_role IS NULL
        OR (holder_kind = 'ORGANIZATION' AND default_for_role IN ('ADMIN', 'GESTOR', 'PROFESSOR', 'STUDENT'))
        OR (holder_kind = 'PLATFORM' AND default_for_role = 'PLATFORM_SUPER_ADMIN')
    ),
    ADD UNIQUE KEY uq_permission_packs_default_role (scope_key, holder_kind, default_for_role);

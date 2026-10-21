CREATE TABLE organizations (
    id            CHAR(36)     NOT NULL PRIMARY KEY,
    slug          VARCHAR(40)  NOT NULL,
    name          VARCHAR(160) NOT NULL,
    status        VARCHAR(20)  NOT NULL,
    logo_url      VARCHAR(2048) NULL,
    primary_color VARCHAR(32)  NULL,
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    UNIQUE KEY uq_organizations_slug (slug),
    CONSTRAINT chk_organizations_slug
        CHECK (slug REGEXP '^[a-z0-9][a-z0-9-]{2,39}$'),
    CONSTRAINT chk_organizations_status
        CHECK (status IN ('ACTIVE', 'SUSPENDED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO organizations (id, slug, name, status, created_at, updated_at)
VALUES ('00000000-0000-4000-8000-000000000001', 'tup',
        'Tecnicatura Universitaria en Programación', 'ACTIVE',
        CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
ON DUPLICATE KEY UPDATE slug = VALUES(slug);

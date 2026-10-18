-- DEC-T02/T16 - one row per (version, role, locale). Content rows are
-- immutable: editing a DRAFT replaces its rows wholesale rather than
-- updating them in place, so no update-history table is needed here; the
-- parent terms_versions_audit row already records that the version changed.
CREATE TABLE terms_version_sections (
    id                CHAR(36)     NOT NULL PRIMARY KEY,
    terms_version_id  CHAR(36)     NOT NULL,
    role              VARCHAR(20)  NOT NULL,
    locale            VARCHAR(10)  NOT NULL,
    content           LONGTEXT     NOT NULL,
    created_at        DATETIME(6)  NOT NULL,
    UNIQUE KEY uq_terms_version_sections (terms_version_id, role, locale),
    KEY idx_terms_version_sections_version (terms_version_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

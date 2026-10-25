-- Every (system pack, permission) pair the startup reconciliation has already considered. A pair is seeded into its
-- base pack the first time it is seen and never again, so a code a platform administrator removed from a base pack
-- stays removed. Nothing is ever deleted from this table.
CREATE TABLE permission_catalog_seen_codes (
    pack_key        VARCHAR(60)  NOT NULL,
    permission_code VARCHAR(120) NOT NULL,
    first_seen_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (pack_key, permission_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- The base pack history reads the platform's pack changes newest first.
CREATE INDEX idx_permission_audit_operation ON permission_audit (operation, created_at);

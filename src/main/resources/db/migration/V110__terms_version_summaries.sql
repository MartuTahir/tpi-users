-- DEC-T09/T16 - the short change summary, one row per (version, locale). Not
-- per-role: the same summary is shown to every role (DEC-T09).
CREATE TABLE terms_version_summaries (
    id                CHAR(36)      NOT NULL PRIMARY KEY,
    terms_version_id  CHAR(36)      NOT NULL,
    locale            VARCHAR(10)   NOT NULL,
    summary           VARCHAR(1000) NOT NULL,
    created_at        DATETIME(6)   NOT NULL,
    UNIQUE KEY uq_terms_version_summaries (terms_version_id, locale),
    KEY idx_terms_version_summaries_version (terms_version_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

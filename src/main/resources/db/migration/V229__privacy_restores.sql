-- Restores from backup: who ran the re-application of the erasures remembered by the ledger bucket.
CREATE TABLE privacy_restores (
    id          CHAR(36)    NOT NULL PRIMARY KEY,
    status      VARCHAR(16) NOT NULL,
    started_by  CHAR(36)    NOT NULL,
    started_at  DATETIME(6) NOT NULL,
    finished_at DATETIME(6) NULL,
    reapplied   INT         NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

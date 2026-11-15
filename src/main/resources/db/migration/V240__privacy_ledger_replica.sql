-- Which erasure-ledger entries are already copied to the ledger bucket. The ledger itself is append-only,
-- so the replication state lives apart (no foreign key: an anchored truncation may remove old entries).
CREATE TABLE erasure_ledger_replica (
    entry_id      CHAR(36)    NOT NULL PRIMARY KEY,
    replicated_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

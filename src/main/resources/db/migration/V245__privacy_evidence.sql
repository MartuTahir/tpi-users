-- Evidence a person (or staff on their behalf) attaches to a data-rights request. Pending files wait under
-- pending/<owner>/ until a request claims them; attached ones live with the request (category C).
CREATE TABLE privacy_evidence (
    id              CHAR(36)     NOT NULL PRIMARY KEY,
    owner_user_id   CHAR(36)     NOT NULL,
    uploaded_by     CHAR(36)     NOT NULL,
    scope_key       VARCHAR(36)  NOT NULL,
    object_key      VARCHAR(200) NOT NULL,
    content_type    VARCHAR(40)  NOT NULL,
    size_bytes      BIGINT       NOT NULL,
    status          VARCHAR(10)  NOT NULL,
    data_request_id CHAR(36)     NULL,
    created_at      DATETIME(6)  NOT NULL,
    attached_at     DATETIME(6)  NULL,
    KEY idx_privacy_evidence_owner (owner_user_id, status),
    KEY idx_privacy_evidence_request (data_request_id),
    KEY idx_privacy_evidence_pending (status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE notification_preferences_audit (
    version                  BIGINT       NOT NULL AUTO_INCREMENT,
    id                       CHAR(36)     NOT NULL,
    user_id                  CHAR(36)     NOT NULL,
    preference_key           VARCHAR(40)  NOT NULL,
    enabled                  TINYINT(1)   NOT NULL,
    created_at               DATETIME(6)  NOT NULL,
    created_user             CHAR(36)     NULL,
    created_service          VARCHAR(100) NULL,
    created_trace_id         CHAR(32)     NULL,
    updated_at               DATETIME(6)  NOT NULL,
    last_updated_user        CHAR(36)     NULL,
    last_updated_service     VARCHAR(100) NULL,
    last_updated_trace_id    CHAR(32)     NULL,
    lock_version             BIGINT       NOT NULL,
    PRIMARY KEY (version),
    KEY idx_notification_preferences_audit_id_version (id, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

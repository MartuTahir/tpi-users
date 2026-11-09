-- Which service applied a published retention template; '*' marks the rollout as announced complete,
-- '!' as announced failed.
CREATE TABLE retention_template_rollouts (
    template_id CHAR(36)    NOT NULL,
    service     VARCHAR(40) NOT NULL,
    applied_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (template_id, service)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

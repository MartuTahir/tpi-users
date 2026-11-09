-- Privacy profile per organization (controller or processor role, data contact, optional AAIP registration)
-- and one for the platform (scope_key PLATFORM). aaip_registration is optional: when empty the cover page and
-- the legend say "database not registered with the AAIP (procedure pending)".
CREATE TABLE privacy_profiles (
    scope_key         VARCHAR(36)  NOT NULL PRIMARY KEY,
    role              VARCHAR(16)  NOT NULL,
    legal_name        VARCHAR(200) NOT NULL,
    address           VARCHAR(300) NOT NULL,
    data_contact      VARCHAR(255) NOT NULL,
    aaip_registration VARCHAR(80)  NULL,
    version           BIGINT       NOT NULL DEFAULT 0,
    updated_by        CHAR(36)     NULL,
    created_at        DATETIME(6)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    CONSTRAINT chk_privacy_profile_role CHECK (role IN ('CONTROLLER', 'PROCESSOR'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Platform floors per category: the minimum term a template may set. C below its recommended value needs
-- a justification and a second org admin; B never 0; D never 0.
CREATE TABLE retention_floors (
    category      CHAR(1)     NOT NULL PRIMARY KEY,
    min_days      INT         NOT NULL,
    recommended_days INT      NOT NULL,
    updated_by    CHAR(36)    NULL,
    updated_at    DATETIME(6) NOT NULL,
    CONSTRAINT chk_floor_category CHECK (category IN ('A', 'B', 'C', 'D'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO retention_floors (category, min_days, recommended_days, updated_at) VALUES
 ('A', 0, 0, NOW(6)),
 ('B', 30, 183, NOW(6)),
 ('C', 730, 1826, NOW(6)),
 ('D', 1, 1826, NOW(6));

-- Versioned retention templates. scope_key is an organization id or PLATFORM. One PUBLISHED per scope at a time.
CREATE TABLE retention_templates (
    id            CHAR(36)    NOT NULL PRIMARY KEY,
    scope_key     VARCHAR(36) NOT NULL,
    version       INT         NOT NULL,
    status        VARCHAR(16) NOT NULL,
    created_by    CHAR(36)    NOT NULL,
    second_approver CHAR(36)  NULL,
    needs_second_approval BOOLEAN NOT NULL DEFAULT FALSE,
    published_at  DATETIME(6) NULL,
    created_at    DATETIME(6) NOT NULL,
    UNIQUE KEY uq_retention_template_version (scope_key, version),
    CONSTRAINT chk_retention_template_status CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'PUBLISHED', 'ARCHIVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE retention_template_terms (
    template_id   CHAR(36)    NOT NULL,
    data_key      VARCHAR(80) NOT NULL,
    term_days     INT         NOT NULL,
    trigger_event VARCHAR(24) NOT NULL,
    action        VARCHAR(24) NOT NULL,
    justification_id CHAR(36) NULL,
    PRIMARY KEY (template_id, data_key),
    CONSTRAINT fk_template_terms_template FOREIGN KEY (template_id) REFERENCES retention_templates (id),
    CONSTRAINT fk_template_terms_catalog FOREIGN KEY (data_key) REFERENCES privacy_data_catalog (data_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Which template version an organization currently applies (NULL: follows the catalog defaults).
ALTER TABLE organizations
    ADD COLUMN retention_template_id CHAR(36) NULL,
    ADD COLUMN retention_template_version INT NULL;

-- Business calendar per scope: non-business dates on top of weekends.
CREATE TABLE privacy_business_calendar (
    scope_key   VARCHAR(36) NOT NULL,
    day         DATE        NOT NULL,
    description VARCHAR(120) NOT NULL,
    created_by  CHAR(36)    NULL,
    created_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (scope_key, day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

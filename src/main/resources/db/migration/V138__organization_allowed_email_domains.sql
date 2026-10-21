CREATE TABLE organization_allowed_email_domains (
    organization_id CHAR(36) NOT NULL,
    domain          VARCHAR(253) NOT NULL,
    PRIMARY KEY (organization_id, domain),
    CONSTRAINT fk_organization_email_domain_organization
        FOREIGN KEY (organization_id) REFERENCES organizations (id),
    CONSTRAINT chk_organization_email_domain_format
        CHECK (domain REGEXP '^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO organization_allowed_email_domains (organization_id, domain)
SELECT '00000000-0000-4000-8000-000000000001', 'frc.utn.edu.ar'
WHERE EXISTS (
    SELECT 1 FROM organizations
    WHERE id = '00000000-0000-4000-8000-000000000001'
);

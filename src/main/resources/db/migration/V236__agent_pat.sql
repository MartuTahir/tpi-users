-- Personal access tokens (PAT) that let a professor's agent exchange a long-lived secret for a
-- short-lived `agent` JWT. Only the SHA-256 of the secret is stored; the secret is shown once at
-- creation. Every row belongs to one organization: there is no default tenant and no backfill.
CREATE TABLE agent_personal_access_tokens (
    id              CHAR(36)     NOT NULL,
    professor_id    CHAR(36)     NOT NULL,
    organization_id CHAR(36)     NOT NULL,
    client_id       VARCHAR(64)  NOT NULL,
    name            VARCHAR(100)  NOT NULL,
    -- SHA-256 of the secret, base64url without padding (always 43 characters). Unique below.
    token_hash      CHAR(43)     NOT NULL,
    token_hint      CHAR(4)      NOT NULL,
    -- Scopes encoding: sorted, single-space separated agent scope names (e.g. "agent.draft agent.read"),
    -- the same string the JWT carries in its `scope` claim. Never empty.
    scopes          VARCHAR(120) NOT NULL,
    created_at      DATETIME(6)  NOT NULL,
    last_used_at    DATETIME(6)  NULL,
    expires_at      DATETIME(6)  NOT NULL,
    revoked_at      DATETIME(6)  NULL,
    revoked_by      CHAR(36)     NULL,
    revoke_reason   VARCHAR(32)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_agent_pat_hash (token_hash),
    KEY idx_agent_pat_owner (organization_id, professor_id),
    KEY idx_agent_pat_professor (professor_id),
    CONSTRAINT fk_agent_pat_professor FOREIGN KEY (professor_id) REFERENCES users (id),
    CONSTRAINT fk_agent_pat_organization FOREIGN KEY (organization_id) REFERENCES organizations (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE organizations
    ADD COLUMN mascot              VARCHAR(32) NOT NULL DEFAULT 'NONE',
    ADD COLUMN mascot_on_sign_in   BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN mascot_for_students BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN mascot_for_staff    BOOLEAN     NOT NULL DEFAULT FALSE;

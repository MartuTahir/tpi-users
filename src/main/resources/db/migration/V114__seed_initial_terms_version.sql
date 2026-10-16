-- DEC-T08 - transparency: this seeds ONLY the version row and its content,
-- already ACTIVE, with the version_code the service used before this
-- feature existed (`users.legal.terms-version=v1`). It assigns no acceptance
-- to anyone: AdminBootstrap/AdminRecoveryCommand still create their account
-- with acceptedTermsVersion NULL, and any pre-existing user keeps whatever
-- version string they already had on their own row.
INSERT INTO terms_versions (id, version_code, status, effective_from, enforcement_date, retired_at,
    created_at, updated_at, lock_version)
VALUES ('00000000-0000-0000-0000-000000000002', 'v1', 'ACTIVE', UTC_TIMESTAMP(6), NULL, NULL,
    UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), 0);

INSERT INTO terms_version_sections (id, terms_version_id, role, locale, content, created_at) VALUES
('00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000002', 'STUDENT', 'es',
 '# Términos y Condiciones · versión v1\n\n1. Esta es una plataforma educativa de la UTN FRC con fines académicos.\n2. Los datos de identidad (nombre, apellido, legajo, email institucional) se usan exclusivamente para identificar a la persona dentro de la plataforma.\n3. No se comparten datos con terceros.\n4. La cuenta es personal e intransferible.',
 UTC_TIMESTAMP(6)),
('00000000-0000-0000-0000-000000000011', '00000000-0000-0000-0000-000000000002', 'PROFESSOR', 'es',
 '# Términos y Condiciones · versión v1\n\n1. Esta es una plataforma educativa de la UTN FRC con fines académicos.\n2. Los datos de identidad (nombre, apellido, legajo, email institucional) se usan exclusivamente para identificar a la persona dentro de la plataforma.\n3. No se comparten datos con terceros.\n4. La cuenta es personal e intransferible.',
 UTC_TIMESTAMP(6)),
('00000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000002', 'GESTOR', 'es',
 '# Términos y Condiciones · versión v1\n\n1. Esta es una plataforma educativa de la UTN FRC con fines académicos.\n2. Los datos de identidad (nombre, apellido, legajo, email institucional) se usan exclusivamente para identificar a la persona dentro de la plataforma.\n3. No se comparten datos con terceros.\n4. La cuenta es personal e intransferible.',
 UTC_TIMESTAMP(6)),
('00000000-0000-0000-0000-000000000013', '00000000-0000-0000-0000-000000000002', 'ADMIN', 'es',
 '# Términos y Condiciones · versión v1\n\n1. Esta es una plataforma educativa de la UTN FRC con fines académicos.\n2. Los datos de identidad (nombre, apellido, legajo, email institucional) se usan exclusivamente para identificar a la persona dentro de la plataforma.\n3. No se comparten datos con terceros.\n4. La cuenta es personal e intransferible.',
 UTC_TIMESTAMP(6));

INSERT INTO terms_version_summaries (id, terms_version_id, locale, summary, created_at)
VALUES ('00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000002', 'es',
    'Versión inicial de los Términos y Condiciones de la plataforma.', UTC_TIMESTAMP(6));

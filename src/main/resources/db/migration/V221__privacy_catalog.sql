-- Encrypted justifications. The audit entry carries only the id and the hash of the plaintext; the text
-- is AES-GCM encrypted with PRIVACY_SEAL_KEY (key_version allows rotation).
CREATE TABLE privacy_audit_justifications (
    id          CHAR(36)       NOT NULL PRIMARY KEY,
    scope_key   VARCHAR(36)    NOT NULL,
    ciphertext  VARBINARY(4096) NOT NULL,
    nonce       VARBINARY(16)  NOT NULL,
    key_version INT            NOT NULL,
    plain_hash  CHAR(64)       NOT NULL,
    created_at  DATETIME(6)    NOT NULL,
    KEY idx_privacy_justifications_scope (scope_key, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Data catalog: one row per kind of personal data (data_key) with its classification, default term,
-- purpose, source, recipients and legal basis. Descriptions are localized (es/en/pt) for the access cover page.
CREATE TABLE privacy_data_catalog (
    data_key        VARCHAR(80)  NOT NULL PRIMARY KEY,
    service         VARCHAR(40)  NOT NULL,
    section         VARCHAR(32)  NOT NULL,
    category        CHAR(1)      NOT NULL,
    trigger_event   VARCHAR(24)  NOT NULL,
    action          VARCHAR(24)  NOT NULL,
    term_days       INT          NOT NULL,
    fixed_term      BOOLEAN      NOT NULL DEFAULT FALSE,
    purpose_code    VARCHAR(40)  NOT NULL,
    source_code     VARCHAR(40)  NOT NULL,
    recipients      VARCHAR(255) NOT NULL,
    legal_basis     VARCHAR(80)  NOT NULL,
    objection_function VARCHAR(40) NULL,
    description_es  VARCHAR(255) NOT NULL,
    description_en  VARCHAR(255) NOT NULL,
    description_pt  VARCHAR(255) NOT NULL,
    created_at      DATETIME(6)  NOT NULL,
    updated_at      DATETIME(6)  NOT NULL,
    CONSTRAINT chk_catalog_category CHECK (category IN ('A', 'B', 'C', 'D')),
    CONSTRAINT chk_catalog_term CHECK (term_days >= 0),
    KEY idx_catalog_service (service)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Functions a person may object to. Seeded ones are applied at once (the T&C say "whenever you want").
CREATE TABLE privacy_objectable_functions (
    function_code  VARCHAR(40)  NOT NULL PRIMARY KEY,
    applied_at_once BOOLEAN     NOT NULL,
    description_es VARCHAR(255) NOT NULL,
    description_en VARCHAR(255) NOT NULL,
    description_pt VARCHAR(255) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO privacy_objectable_functions (function_code, applied_at_once, description_es, description_en, description_pt) VALUES
 ('STUDY_RHYTHM', TRUE, 'Ritmo de estudio', 'Study rhythm', 'Ritmo de estudo'),
 ('RANKING_VISIBILITY', TRUE, 'Aparecer en el ranking', 'Appearing in the ranking', 'Aparecer no ranking'),
 ('NON_ESSENTIAL_NOTIFICATIONS', TRUE, 'Notificaciones no esenciales', 'Non-essential notifications', 'Notificacoes nao essenciais');

-- Services the orchestrator expects an answer from (a snapshot is taken when an execution opens).
CREATE TABLE privacy_expected_services (
    service     VARCHAR(40) NOT NULL PRIMARY KEY,
    integrated  BOOLEAN     NOT NULL,
    enabled     BOOLEAN     NOT NULL,
    updated_at  DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO privacy_expected_services (service, integrated, enabled, updated_at) VALUES
 ('users', TRUE, TRUE, NOW(6));

-- Users catalog (source: tpi-legal auditorias/datos/users.html plus V210-V219). Categories follow
-- CLASIFICACION-DE-DATOS-Y-RETENCION: A immediate, B dissociate then purge, C block, D anonymize.
-- term_days: B 6 months (183), C 5 years (1826). login_history has its own fixed 30 days (T&C cl. 3).
INSERT INTO privacy_data_catalog (data_key, service, section, category, trigger_event, action, term_days, fixed_term,
    purpose_code, source_code, recipients, legal_basis, objection_function, description_es, description_en, description_pt,
    created_at, updated_at) VALUES
 ('users.identity', 'users', 'PROFILE', 'C', 'DEACTIVATION', 'ANONYMIZE', 1826, FALSE, 'ACCOUNT_MANAGEMENT', 'DATA_SUBJECT',
  'NONE', 'LEGAL_OBLIGATION', NULL,
  'Nombre, correo y legajo de tu cuenta', 'Name, e-mail and student number of your account', 'Nome, e-mail e matricula da sua conta', NOW(6), NOW(6)),
 ('users.credentials', 'users', 'SECURITY', 'A', 'DEACTIVATION', 'DELETE', 0, FALSE, 'AUTHENTICATION', 'DATA_SUBJECT',
  'NONE', 'CONTRACT', NULL,
  'Contrasena, segundo factor y codigos de recuperacion', 'Password, second factor and recovery codes', 'Senha, segundo fator e codigos de recuperacao', NOW(6), NOW(6)),
 ('users.linked_accounts', 'users', 'SECURITY', 'A', 'DEACTIVATION', 'DELETE', 0, FALSE, 'AUTHENTICATION', 'DATA_SUBJECT',
  'GOOGLE,GIT_PROVIDER', 'CONSENT', NULL,
  'Vinculos con Google y proveedores Git, correo secundario', 'Google and Git provider links, secondary e-mail', 'Vinculos com Google e provedores Git, e-mail secundario', NOW(6), NOW(6)),
 ('users.profile', 'users', 'PROFILE', 'A', 'DEACTIVATION', 'DELETE', 0, FALSE, 'ACCOUNT_MANAGEMENT', 'DATA_SUBJECT',
  'NONE', 'CONTRACT', NULL,
  'Descripcion, enlaces, pais, foto, avatar y banner', 'Description, links, country, photo, avatar and banner', 'Descricao, links, pais, foto, avatar e banner', NOW(6), NOW(6)),
 ('users.permissions', 'users', 'SECURITY', 'A', 'DEACTIVATION', 'DELETE', 0, FALSE, 'AUTHORIZATION', 'SYSTEM',
  'NONE', 'CONTRACT', NULL,
  'Permisos y paquetes asignados a tu cuenta', 'Permissions and packs assigned to your account', 'Permissoes e pacotes atribuidos a sua conta', NOW(6), NOW(6)),
 ('users.preferences', 'users', 'PROFILE', 'A', 'DEACTIVATION', 'DELETE', 0, FALSE, 'ACCOUNT_MANAGEMENT', 'DATA_SUBJECT',
  'NONE', 'CONTRACT', 'NON_ESSENTIAL_NOTIFICATIONS',
  'Preferencias y notificaciones', 'Preferences and notifications', 'Preferencias e notificacoes', NOW(6), NOW(6)),
 ('users.sessions', 'users', 'SECURITY', 'A', 'DEACTIVATION', 'DELETE', 0, FALSE, 'AUTHENTICATION', 'SYSTEM',
  'NONE', 'CONTRACT', NULL,
  'Sesiones y navegadores de confianza', 'Sessions and trusted browsers', 'Sessoes e navegadores confiaveis', NOW(6), NOW(6)),
 ('users.activity', 'users', 'SECURITY', 'B', 'DEACTIVATION', 'DISSOCIATE', 183, FALSE, 'SECURITY', 'SYSTEM',
  'NONE', 'LEGITIMATE_INTEREST', NULL,
  'Primer y ultimo acceso', 'First and last access', 'Primeiro e ultimo acesso', NOW(6), NOW(6)),
 ('users.login_history', 'users', 'SECURITY', 'B', 'RECORD_DATE', 'DELETE', 30, TRUE, 'SECURITY', 'SYSTEM',
  'NONE', 'LEGITIMATE_INTEREST', NULL,
  'Historial de ingresos (30 dias desde cada registro)', 'Login history (30 days from each record)', 'Historico de acessos (30 dias de cada registro)', NOW(6), NOW(6)),
 ('users.profile_history', 'users', 'PROFILE', 'B', 'DEACTIVATION', 'DISSOCIATE', 183, FALSE, 'ACCOUNT_MANAGEMENT', 'SYSTEM',
  'NONE', 'LEGITIMATE_INTEREST', NULL,
  'Historia de cambios del perfil', 'Profile change history', 'Historico de alteracoes do perfil', NOW(6), NOW(6)),
 ('users.signup_requests', 'users', 'PROFILE', 'B', 'DEACTIVATION', 'DISSOCIATE', 183, FALSE, 'ACCOUNT_MANAGEMENT', 'DATA_SUBJECT',
  'NONE', 'CONTRACT', NULL,
  'Pedidos de alta con motivo', 'Sign-up requests with reason', 'Pedidos de cadastro com motivo', NOW(6), NOW(6)),
 ('users.outbox', 'users', 'SYSTEM', 'B', 'DEACTIVATION', 'DISSOCIATE', 183, FALSE, 'SYSTEM_OPERATION', 'SYSTEM',
  'KAFKA_SUBSCRIBERS', 'LEGITIMATE_INTEREST', NULL,
  'Mensajes pendientes de envio a otros servicios', 'Messages pending delivery to other services', 'Mensagens pendentes de envio a outros servicos', NOW(6), NOW(6)),
 ('users.terms_acceptances', 'users', 'LEGAL', 'C', 'DEACTIVATION', 'ANONYMIZE', 1826, FALSE, 'LEGAL_EVIDENCE', 'DATA_SUBJECT',
  'NONE', 'LEGAL_OBLIGATION', NULL,
  'Aceptaciones de terminos y condiciones', 'Terms and conditions acceptances', 'Aceites dos termos e condicoes', NOW(6), NOW(6)),
 ('users.audit_trails', 'users', 'LEGAL', 'C', 'DEACTIVATION', 'ANONYMIZE', 1826, FALSE, 'LEGAL_EVIDENCE', 'SYSTEM',
  'NONE', 'LEGAL_OBLIGATION', NULL,
  'Auditorias de permisos, organizacion y cuenta', 'Permission, organization and account audits', 'Auditorias de permissoes, organizacao e conta', NOW(6), NOW(6)),
 ('users.data_requests', 'users', 'LEGAL', 'C', 'COMPLETION', 'ANONYMIZE', 1826, FALSE, 'LEGAL_EVIDENCE', 'DATA_SUBJECT',
  'NONE', 'LEGAL_OBLIGATION', NULL,
  'Tus solicitudes de derechos sobre datos', 'Your data-rights requests', 'Seus pedidos de direitos sobre dados', NOW(6), NOW(6)),
 ('users.processed_events', 'users', 'SYSTEM', 'D', 'RECORD_DATE', 'ANONYMIZE', 0, FALSE, 'SYSTEM_OPERATION', 'SYSTEM',
  'NONE', 'LEGITIMATE_INTEREST', NULL,
  'Registro tecnico de eventos procesados (sin datos personales)', 'Technical record of processed events (no personal data)', 'Registro tecnico de eventos processados (sem dados pessoais)', NOW(6), NOW(6));

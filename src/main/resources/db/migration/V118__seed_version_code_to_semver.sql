-- The admin panel's version-code field moved to a strict semantic-version format
-- (vX.Y.Z); the seeded initial version predates that and still reads "v1", which
-- displays inconsistently next to every version created since. V115 already ran
-- in every environment, so its INSERT is left untouched (Flyway migrations are
-- append-only - editing an applied one breaks its checksum) and this just
-- normalizes that one row's code instead.
UPDATE terms_versions SET version_code = 'v1.0.0'
WHERE id = '00000000-0000-0000-0000-000000000002' AND version_code = 'v1';

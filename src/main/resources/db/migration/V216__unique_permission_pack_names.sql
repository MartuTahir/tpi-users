-- A pack name is unique among the live packs of its scope, with the same rule as its key. The oldest pack keeps a
-- repeated name; the others get the start of their id, so the suffix cannot take a name another pack already has
-- (a counter could: Tutor, Tutor and Tutor (2) were valid before this index). Name and suffix fit in 120 characters.
UPDATE permission_packs AS pack
JOIN (
    SELECT id, ROW_NUMBER() OVER (PARTITION BY scope_key, name ORDER BY created_at, id) AS position_in_name
    FROM permission_packs
    WHERE deleted_at IS NULL
) AS ranked ON ranked.id = pack.id
SET pack.name = CONCAT(LEFT(pack.name, 109), ' (', LEFT(pack.id, 8), ')'),
    pack.updated_at = UTC_TIMESTAMP(6)
WHERE ranked.position_in_name > 1;

ALTER TABLE permission_packs
    ADD COLUMN active_name VARCHAR(120) GENERATED ALWAYS AS
        (IF(deleted_at IS NULL, name, NULL)) STORED,
    ADD UNIQUE KEY uq_permission_packs_active_name (scope_key, active_name);

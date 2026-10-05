-- DEC-50: the legajo is unique for the whole history, not only among active
-- rows. Unlike the e-mail (DEC-21), it is a strong identity key that is never
-- reused: a deactivated student's legajo keeps blocking a new registration.
-- MySQL allows several NULLs in a unique index, so PROFESSOR/GESTOR/ADMIN
-- accounts (legajo NULL) never compete.
--
-- ROLLOUT: nothing enforced uniqueness before this key, so this ALTER fails on
-- any environment that already holds duplicate legajos, and users-service does
-- not start. Check every database with real or leftover data first:
--
--   SELECT legajo, COUNT(*) FROM users
--   WHERE legajo IS NOT NULL
--   GROUP BY legajo HAVING COUNT(*) > 1;
--
-- Fix the data before deploying: which account keeps the legajo is a data
-- decision, not a schema one, and this migration does not make it. If a run
-- already failed, clean the data and `flyway repair` before restarting.
ALTER TABLE users
    ADD UNIQUE KEY uq_users_legajo (legajo);

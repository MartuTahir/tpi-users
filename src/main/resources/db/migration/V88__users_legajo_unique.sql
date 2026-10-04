-- DEC-50: the legajo is unique for the whole history, not only among active
-- rows. Unlike the e-mail (DEC-21), it is a strong identity key that is never
-- reused: a deactivated student's legajo keeps blocking a new registration.
-- MySQL allows several NULLs in a unique index, so PROFESSOR/GESTOR/ADMIN
-- accounts (legajo NULL) never compete.
ALTER TABLE users
    ADD UNIQUE KEY uq_users_legajo (legajo);

-- DEC-T01 - accepting a SCHEDULED version ahead of its effective date must
-- not touch terms_version_accepted: that column is what the TERMS gate
-- compares against the ACTIVE version, so overwriting it with a future
-- version's code left the account looking like it never accepted the one
-- that is actually live right now, and the gate blocked it. This column
-- holds that early acceptance separately; the activation job promotes it
-- into terms_version_accepted once the pre-accepted version really goes
-- ACTIVE (TermsVersionActivationJob), without the user doing anything again.
ALTER TABLE users ADD COLUMN pre_accepted_terms_version VARCHAR(50) NULL AFTER terms_version_accepted;
ALTER TABLE users_audit ADD COLUMN pre_accepted_terms_version VARCHAR(50) NULL AFTER terms_version_accepted;

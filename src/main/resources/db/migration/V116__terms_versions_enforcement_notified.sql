-- DEC-T15 - bookkeeping for the activation job: when (if ever) the
-- TermsVersionEnforcementReached event was published for this version's
-- enforcement_date, so a periodic poll fires it exactly once rather than on
-- every tick after the date is crossed.
ALTER TABLE terms_versions ADD COLUMN enforcement_notified_at DATETIME(6) NULL;
ALTER TABLE terms_versions_audit ADD COLUMN enforcement_notified_at DATETIME(6) NULL;

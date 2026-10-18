-- DEC-T24 - the cancellation notice is now a per-account pending marker, set
-- at cancel time for exactly the accounts that were told about the launch
-- (they dismissed its advance notice or pre-accepted it) and cleared when
-- they acknowledge it. It replaces terms_cancelled_notice_seen_version (V120),
-- which recorded the code of the last notice *seen*: that key suppressed a
-- later cancellation that reused the same version code, and gave the notice
-- to every account whether or not it had ever heard of the launch. The old
-- column shipped in an unmerged branch, so it holds nothing worth migrating.
ALTER TABLE users DROP COLUMN terms_cancelled_notice_seen_version;
ALTER TABLE users_audit DROP COLUMN terms_cancelled_notice_seen_version;
ALTER TABLE users ADD COLUMN cancelled_terms_notice_version VARCHAR(50) NULL;
ALTER TABLE users_audit ADD COLUMN cancelled_terms_notice_version VARCHAR(50) NULL;

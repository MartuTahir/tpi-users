-- DEC-T24 - bookkeeping for the cancel-notice feature: when (if ever) a
-- SCHEDULED version was cancelled back to DRAFT. Separate from updated_at,
-- which every transition touches, so the "most recently cancelled" version
-- can be found directly instead of guessing from a DRAFT's updated_at.
ALTER TABLE terms_versions ADD COLUMN cancelled_at DATETIME(6) NULL;
ALTER TABLE terms_versions_audit ADD COLUMN cancelled_at DATETIME(6) NULL;

-- Tracks which cancellation a user already acknowledged, the same idiom as
-- terms_last_seen_version (V114) but kept as its own column: the two notices
-- are independent (dismissing "there's a version coming" must not also
-- silently dismiss "that launch got cancelled" for a version whose code was
-- already recorded in terms_last_seen_version from when it was upcoming).
ALTER TABLE users ADD COLUMN terms_cancelled_notice_seen_version VARCHAR(50) NULL;
ALTER TABLE users_audit ADD COLUMN terms_cancelled_notice_seen_version VARCHAR(50) NULL;

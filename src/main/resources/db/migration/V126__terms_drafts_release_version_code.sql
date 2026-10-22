-- A draft only holds a version code from the moment it is scheduled, and gives it back if the
-- launch is cancelled. Drafts that predate that rule kept the code they were created with (or the one
-- a cancelled launch left behind), which blocked it for every other draft; they get it back here.
UPDATE terms_versions SET version_code = NULL WHERE status = 'DRAFT';

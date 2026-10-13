-- Profile banner: the object key of the image shown on the mini profile card.
-- users_audit must carry the real column: the audit listener copies every
-- mapped field, and the next profile update fails if one is missing.
ALTER TABLE users
    ADD COLUMN banner_ref VARCHAR(255) NULL AFTER avatar_ref;

ALTER TABLE users_audit
    ADD COLUMN banner_ref VARCHAR(255) NULL AFTER avatar_ref;

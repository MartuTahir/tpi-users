-- Extended profile: optional workplace and up to four social profile URLs.
ALTER TABLE user_profile_details
    ADD COLUMN workplace VARCHAR(100) NULL AFTER description,
    ADD COLUMN social_links VARCHAR(2000) NULL AFTER workplace;

ALTER TABLE user_profile_details_audit
    ADD COLUMN workplace VARCHAR(100) NULL AFTER description,
    ADD COLUMN social_links VARCHAR(2000) NULL AFTER workplace;

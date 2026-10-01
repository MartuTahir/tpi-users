-- HU #4075 - short free-text bio on the caller's extended profile.
ALTER TABLE user_profile_details
    ADD COLUMN description VARCHAR(250) NULL AFTER time_zone;

ALTER TABLE user_profile_details_audit
    ADD COLUMN description VARCHAR(250) NULL AFTER time_zone;

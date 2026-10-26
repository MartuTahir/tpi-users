-- An account whose main e-mail is a Gmail can link that same Gmail. Google then is
-- the main e-mail, not the backup address, so the backup stays free for any other
-- address. The mirror rule keeps holding for every other case: while Google is
-- linked the backup address is Google's, unless Google's address is the main one.
ALTER TABLE users DROP CHECK chk_users_google_mirror;

ALTER TABLE users
    ADD CONSTRAINT chk_users_google_mirror
        CHECK (google_sub IS NULL OR google_email = email
            OR secondary_email IS NULL OR secondary_email = google_email);

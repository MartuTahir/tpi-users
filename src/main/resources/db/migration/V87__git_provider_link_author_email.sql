-- DEC-BB-13: Bitbucket commit author is the account email. GitHub leaves this
-- NULL. The audit listener copies every mapped column, so both tables carry it.
ALTER TABLE user_git_provider_links
    ADD COLUMN author_email VARCHAR(254) NULL;

ALTER TABLE user_git_provider_links_audit
    ADD COLUMN author_email VARCHAR(254) NULL;

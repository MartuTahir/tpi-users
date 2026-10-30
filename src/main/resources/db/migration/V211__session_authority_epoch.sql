-- Additive authority fence; existing sessions deserialize their absent epoch as zero.
-- V210 is owned by the organization Git permissions change on develop.
ALTER TABLE users ADD COLUMN auth_epoch BIGINT NOT NULL DEFAULT 0;
ALTER TABLE users ADD CONSTRAINT ck_users_auth_epoch CHECK (auth_epoch >= 0);
-- The Hibernate audit listener copies every mapped column before an update.
ALTER TABLE users_audit ADD COLUMN auth_epoch BIGINT NOT NULL DEFAULT 0;

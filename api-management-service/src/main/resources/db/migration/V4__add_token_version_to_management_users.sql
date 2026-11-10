-- Incremented whenever a user's credentials, status or identity change.
-- Tokens carry the version they were issued with, and a mismatch revokes them.
ALTER TABLE management_users
    ADD COLUMN token_version BIGINT NOT NULL DEFAULT 0;

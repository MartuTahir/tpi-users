-- #131 - the retention purge deletes by age across every user. The existing
-- (user_id, logged_in_at) index cannot serve `WHERE logged_in_at < ?`, so
-- without this one each purge batch would scan the whole table.
CREATE INDEX idx_login_history_logged_in_at ON login_history (logged_in_at);

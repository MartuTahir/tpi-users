-- Directory search (#141) matches first and last names by prefix. The legajo
-- and the active e-mail already have unique indexes; the names had none.
ALTER TABLE users
    ADD KEY idx_users_last_names_first_names (last_names, first_names),
    ADD KEY idx_users_first_names (first_names);

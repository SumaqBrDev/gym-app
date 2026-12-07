-- Clerk refuses a dot in a username (422 form_username_invalid_character), and the Clerk username is
-- `{gym code}_{username}`, so a username with a dot can never be provisioned. The accepted alphabet becomes
-- lowercase letters, digits and hyphen, not starting or ending with a hyphen (`_` stays the gym-code separator).
--
-- The new rule is added NOT VALID and validated in a second step: that keeps the lock short on a populated table, and
-- the validation (which scans every row, ignoring row level security) fails the whole migration, naming
-- `app_user_username_format`, if any row still holds a dot. Flyway runs this file in one transaction, so a failure
-- leaves the V3 constraint untouched. Nothing is rewritten silently: renaming a user would also break the
-- `{gym code}_{username}` link to Clerk. If it ever fails, rename or remove those rows first, then migrate again.
alter table app_user drop constraint app_user_username_format;
alter table app_user
    add constraint app_user_username_format check (username ~ '^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$') not valid;
alter table app_user validate constraint app_user_username_format;

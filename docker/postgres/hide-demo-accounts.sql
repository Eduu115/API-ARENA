-- Hides the demo accounts of init-db.sql from the rankings and the challenge counters by marking
-- them inactive. Deletes nothing. Only for production: local environments use these accounts to log in.
--
--   docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < docker/postgres/hide-demo-accounts.sql
--
-- Idempotent. To undo it, reactivate the accounts from the admin console, or:
--   UPDATE users SET is_active = true, deactivated_at = NULL WHERE email LIKE '%@apiarena.dev';
SET lock_timeout = '5s';
UPDATE users
SET is_active = false, deactivated_at = now()
WHERE is_active
  AND email IN ('arclight@apiarena.dev', 'byterunner@apiarena.dev', 'profoak@apiarena.dev', 'sysop@apiarena.dev',
                'nullpointer@apiarena.dev', 'devmaria@apiarena.dev', 'profsanchez@apiarena.dev', 'kodekat@apiarena.dev');

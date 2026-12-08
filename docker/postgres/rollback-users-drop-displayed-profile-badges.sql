-- Rollback for alter-users-drop-displayed-profile-badges.sql: brings the column back,
-- empty. Its values were all NULL when it was dropped; the selection itself lives in
-- user_profile_badges.displayed and is not affected.
--
--   docker exec -i apiarena-postgres psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
--     < docker/postgres/rollback-users-drop-displayed-profile-badges.sql
ALTER TABLE users ADD COLUMN IF NOT EXISTS displayed_profile_badges TEXT;

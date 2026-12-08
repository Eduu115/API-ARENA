-- Contract step of alter-user-profile-badges-displayed.sql: the displayed selection
-- lives in user_profile_badges.displayed, and users.displayed_profile_badges (a JSON
-- array in a text column) is no longer mapped or read by any code. Every row is NULL
-- in production (08/12/2026), so nothing is lost. Idempotent.
-- Backup first (scripts/db-backup.sh), then:
--
--   docker exec -i apiarena-postgres psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
--     < docker/postgres/alter-users-drop-displayed-profile-badges.sql
BEGIN;
ALTER TABLE users DROP COLUMN IF EXISTS displayed_profile_badges;
COMMIT;

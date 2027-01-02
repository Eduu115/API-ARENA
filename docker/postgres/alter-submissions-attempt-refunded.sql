-- Marks the submissions that failed because of the platform: they do not count for the daily
-- limit or the cooldown. Apply before deploying submission-service. Existing rows stay false.
--
--   docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < docker/postgres/alter-submissions-attempt-refunded.sql
--
-- Idempotent. With a constant default, PostgreSQL does not rewrite the table.
SET lock_timeout = '5s';
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS attempt_refunded BOOLEAN NOT NULL DEFAULT false;

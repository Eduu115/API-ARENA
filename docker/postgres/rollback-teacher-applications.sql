-- Rollback for create-teacher-applications.sql.
-- Drops the two teacher-application tables and every row in them (applications and codes).
-- Users who were already approved keep users.role = 'TEACHER'; this does not demote anyone.
-- Take a backup first if any application rows exist (scripts/db-backup.sh).
--
--   docker exec -i apiarena-postgres psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
--     < docker/postgres/rollback-teacher-applications.sql
--
-- Roll back the auth-service binary too: with ddl-auto=update the new one would recreate bare tables.

BEGIN;
DROP TABLE IF EXISTS teacher_application_email_codes;
DROP TABLE IF EXISTS teacher_applications;
COMMIT;

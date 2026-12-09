-- Rollback of create-hot-path-indexes.sql (B01). Drops only the indexes that script adds;
-- the pre-existing ones (idx_submissions_user_id, idx_challenges_difficulty, ...) stay.
-- No rows change. DROP INDEX CONCURRENTLY cannot run in a transaction: no BEGIN/COMMIT.
-- Also used to clear an INVALID index left by an interrupted create.
--
--   docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < docker/postgres/rollback-hot-path-indexes.sql

DROP INDEX CONCURRENTLY IF EXISTS idx_submissions_user_created;
DROP INDEX CONCURRENTLY IF EXISTS idx_submissions_user_challenge_created;
DROP INDEX CONCURRENTLY IF EXISTS idx_submissions_challenge_status_completed;
DROP INDEX CONCURRENTLY IF EXISTS idx_submissions_zip_retention;
DROP INDEX CONCURRENTLY IF EXISTS idx_submissions_best_completed;
DROP INDEX CONCURRENTLY IF EXISTS idx_challenges_active_created;
DROP INDEX CONCURRENTLY IF EXISTS idx_challenges_active_difficulty;
DROP INDEX CONCURRENTLY IF EXISTS idx_challenges_active_category;
DROP INDEX CONCURRENTLY IF EXISTS idx_challenges_active_featured;
DROP INDEX CONCURRENTLY IF EXISTS idx_challenges_author_created;
DROP INDEX CONCURRENTLY IF EXISTS idx_leaderboard_challenge_score;
DROP INDEX CONCURRENTLY IF EXISTS idx_leaderboard_user_score;
DROP INDEX CONCURRENTLY IF EXISTS idx_notifications_user_unread;
DROP INDEX CONCURRENTLY IF EXISTS idx_notifications_user_importance;
DROP INDEX CONCURRENTLY IF EXISTS idx_users_student_elo;
DROP INDEX CONCURRENTLY IF EXISTS idx_users_student_level;
DROP INDEX CONCURRENTLY IF EXISTS idx_product_events_user_time;

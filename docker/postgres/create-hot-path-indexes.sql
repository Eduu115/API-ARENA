-- B01 (docs/DB-ARCHITECTURE-PLAN.md): composite and partial indexes for the queries that
-- run on every page load (catalog, history, leaderboards, notifications, rankings).
-- Additive only: no table, row or existing index changes. No service rebuild.
--
-- Maintainer (live database — take a verified backup first, scripts/db-backup.sh):
--   docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < docker/postgres/create-hot-path-indexes.sql
--
-- CREATE INDEX CONCURRENTLY cannot run inside a transaction, so there is no BEGIN/COMMIT:
-- each statement commits on its own and writes keep flowing while it builds. If one is
-- interrupted it leaves an INVALID index, IF NOT EXISTS would then skip it, so the block
-- at the end fails loudly instead. Fix: rollback-hot-path-indexes.sql, then re-run this.
-- Idempotent and safe to re-run.
--
-- The trigram indexes from the plan (admin and challenge search) are not here: they need
-- pg_trgm and a rehearsal EXPLAIN first.
-- Rollback: rollback-hot-path-indexes.sql.

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_submissions_user_created
    ON submissions (user_id, created_at DESC, id DESC);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_submissions_user_challenge_created
    ON submissions (user_id, challenge_id, created_at DESC);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_submissions_challenge_status_completed
    ON submissions (challenge_id, status, completed_at DESC, id DESC);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_submissions_zip_retention
    ON submissions (created_at) WHERE zip_file_path IS NOT NULL;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_submissions_best_completed
    ON submissions (user_id, challenge_id, total_score DESC)
    WHERE status = 'COMPLETED';

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_challenges_active_created
    ON challenges (created_at DESC) WHERE is_active = TRUE;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_challenges_active_difficulty
    ON challenges (difficulty, id) WHERE is_active = TRUE;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_challenges_active_category
    ON challenges (category_id, id) WHERE is_active = TRUE;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_challenges_active_featured
    ON challenges (id) WHERE is_active = TRUE AND featured = TRUE;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_challenges_author_created
    ON challenges (created_by, created_at DESC);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_leaderboard_challenge_score
    ON leaderboard_entries (challenge_id, score DESC, completion_time_seconds ASC NULLS LAST);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_leaderboard_user_score
    ON leaderboard_entries (user_id, score DESC);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_notifications_user_unread
    ON notifications (user_id, created_at DESC) WHERE read_at IS NULL;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_notifications_user_importance
    ON notifications (user_id, importance, created_at DESC);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_users_student_elo
    ON users (rating DESC, experience_points DESC, id)
    WHERE role = 'STUDENT' AND is_active = TRUE;
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_users_student_level
    ON users (level DESC, experience_points DESC, id)
    WHERE role = 'STUDENT' AND is_active = TRUE;

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_product_events_user_time
    ON product_events (user_id, occurred_at DESC) WHERE user_id IS NOT NULL;

-- Every index above must exist and be valid.
DO $$
DECLARE
    expected TEXT[] := ARRAY[
        'idx_submissions_user_created', 'idx_submissions_user_challenge_created',
        'idx_submissions_challenge_status_completed', 'idx_submissions_zip_retention',
        'idx_submissions_best_completed', 'idx_challenges_active_created',
        'idx_challenges_active_difficulty', 'idx_challenges_active_category',
        'idx_challenges_active_featured', 'idx_challenges_author_created',
        'idx_leaderboard_challenge_score', 'idx_leaderboard_user_score',
        'idx_notifications_user_unread', 'idx_notifications_user_importance',
        'idx_users_student_elo', 'idx_users_student_level', 'idx_product_events_user_time'];
    bad TEXT;
BEGIN
    SELECT string_agg(e.name, ', ' ORDER BY e.name) INTO bad
    FROM unnest(expected) AS e(name)
    LEFT JOIN pg_class c ON c.relname = e.name AND c.relkind = 'i'
                        AND c.relnamespace = 'public'::regnamespace
    LEFT JOIN pg_index i ON i.indexrelid = c.oid
    WHERE i.indexrelid IS NULL OR NOT i.indisvalid;
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'B01: missing or INVALID indexes: %. Run rollback-hot-path-indexes.sql, then this script again.', bad;
    END IF;
    RAISE NOTICE 'B01 ok: % hot-path indexes valid', cardinality(expected);
END $$;

-- Rollback for alter-align-foreign-keys-with-init-db.sql: drops the keys it added
-- and puts back Hibernate's NO ACTION keys on user_profile_badges, so the schema is
-- as it was before. Orphan rows it deleted are not restored (they referenced users
-- that no longer exist); restore them from the pre-migration backup if ever needed.
--
--   docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < docker/postgres/rollback-align-foreign-keys-with-init-db.sql
BEGIN;
ALTER TABLE IF EXISTS user_profile_badges           DROP CONSTRAINT IF EXISTS user_profile_badges_user_id_fkey;
ALTER TABLE IF EXISTS user_profile_badges           DROP CONSTRAINT IF EXISTS user_profile_badges_badge_id_fkey;
ALTER TABLE IF EXISTS user_streak_state             DROP CONSTRAINT IF EXISTS user_streak_state_user_id_fkey;
ALTER TABLE IF EXISTS user_weekly_progress          DROP CONSTRAINT IF EXISTS user_weekly_progress_user_id_fkey;
ALTER TABLE IF EXISTS user_weekly_streak_challenges DROP CONSTRAINT IF EXISTS user_weekly_streak_challenges_user_id_fkey;
ALTER TABLE IF EXISTS user_two_factor_methods       DROP CONSTRAINT IF EXISTS user_two_factor_methods_user_id_fkey;
ALTER TABLE IF EXISTS two_factor_email_codes        DROP CONSTRAINT IF EXISTS two_factor_email_codes_user_id_fkey;
ALTER TABLE IF EXISTS social_activity_entries       DROP CONSTRAINT IF EXISTS social_activity_entries_user_id_fkey;
ALTER TABLE IF EXISTS social_posts                  DROP CONSTRAINT IF EXISTS social_posts_user_id_fkey;
ALTER TABLE IF EXISTS social_post_scores            DROP CONSTRAINT IF EXISTS social_post_scores_post_id_fkey;
ALTER TABLE IF EXISTS social_post_test_results      DROP CONSTRAINT IF EXISTS social_post_test_results_post_id_fkey;
ALTER TABLE IF EXISTS social_privacy_settings       DROP CONSTRAINT IF EXISTS social_privacy_settings_user_id_fkey;
ALTER TABLE IF EXISTS social_reactions              DROP CONSTRAINT IF EXISTS social_reactions_user_id_fkey;
ALTER TABLE IF EXISTS social_reports                DROP CONSTRAINT IF EXISTS social_reports_reporter_user_id_fkey;
ALTER TABLE user_profile_badges ADD CONSTRAINT fk22yocvvhp0aph43e494465sw8 FOREIGN KEY (user_id) REFERENCES users(id);
ALTER TABLE user_profile_badges ADD CONSTRAINT fkk00k883pu60841a93xm9jnxep FOREIGN KEY (badge_id) REFERENCES profile_badge_definitions(id);
COMMIT;

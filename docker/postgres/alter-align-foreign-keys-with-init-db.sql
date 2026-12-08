-- Align production foreign keys with init-db.sql.
--
-- Some tables were first created by Hibernate (ddl-auto=update) before their
-- create/alter script ran, so `CREATE TABLE IF NOT EXISTS` was a no-op and the
-- REFERENCES ... ON DELETE CASCADE in init-db.sql never reached production:
--   * 12 foreign keys are missing (2FA, weekly streak, social);
--   * user_profile_badges has Hibernate's NO ACTION keys, so deleting an
--     account that owns badges fails, and the other rows were left behind.
-- This adds every missing key with the same ON DELETE as init-db.sql, after
-- removing rows that point to a user/post that no longer exists (on 08/12/2026:
-- one user_streak_state row). Idempotent: a key that already has the right
-- target and ON DELETE is left alone. Backup first (scripts/db-backup.sh), then:
--
--   docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < docker/postgres/alter-align-foreign-keys-with-init-db.sql
BEGIN;

DO $$
DECLARE
  -- table, column, referenced table, ON DELETE (c = CASCADE), as in init-db.sql
  fks CONSTANT text[][] := ARRAY[
    ['user_profile_badges',           'user_id',          'users',                     'c'],
    ['user_profile_badges',           'badge_id',         'profile_badge_definitions', 'c'],
    ['user_streak_state',             'user_id',          'users',                     'c'],
    ['user_weekly_progress',          'user_id',          'users',                     'c'],
    ['user_weekly_streak_challenges', 'user_id',          'users',                     'c'],
    ['user_two_factor_methods',       'user_id',          'users',                     'c'],
    ['two_factor_email_codes',        'user_id',          'users',                     'c'],
    ['social_activity_entries',       'user_id',          'users',                     'c'],
    ['social_posts',                  'user_id',          'users',                     'c'],
    ['social_post_scores',            'post_id',          'social_posts',              'c'],
    ['social_post_test_results',      'post_id',          'social_posts',              'c'],
    ['social_privacy_settings',       'user_id',          'users',                     'c'],
    ['social_reactions',              'user_id',          'users',                     'c'],
    ['social_reports',                'reporter_user_id', 'users',                     'c']
  ];
  t text; c text; ref text; act text; con record; ok boolean; n bigint;
BEGIN
  FOR i IN 1 .. array_length(fks, 1) LOOP
    t := fks[i][1]; c := fks[i][2]; ref := fks[i][3]; act := fks[i][4];
    IF to_regclass(t) IS NULL THEN
      RAISE NOTICE 'skip %: table does not exist', t;
      CONTINUE;
    END IF;

    -- Is there already a single-column key on t.c to ref with the right ON DELETE?
    SELECT EXISTS (
      SELECT 1 FROM pg_constraint k
      JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = k.conkey[1]
      WHERE k.contype = 'f' AND k.conrelid = t::regclass AND array_length(k.conkey, 1) = 1
        AND a.attname = c AND k.confrelid = ref::regclass AND k.confdeltype = act::"char"
    ) INTO ok;
    IF ok THEN
      CONTINUE;
    END IF;

    -- Drop keys on that column that point elsewhere or use another ON DELETE.
    FOR con IN
      SELECT k.conname FROM pg_constraint k
      JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = k.conkey[1]
      WHERE k.contype = 'f' AND k.conrelid = t::regclass AND array_length(k.conkey, 1) = 1 AND a.attname = c
    LOOP
      EXECUTE format('ALTER TABLE %I DROP CONSTRAINT %I', t, con.conname);
      RAISE NOTICE '%: dropped %', t, con.conname;
    END LOOP;

    -- Rows pointing to something that no longer exists would block the key.
    EXECUTE format('DELETE FROM %I x WHERE x.%I IS NOT NULL AND NOT EXISTS (SELECT 1 FROM %I r WHERE r.id = x.%I)', t, c, ref, c);
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n > 0 THEN
      RAISE NOTICE '%: deleted % orphan row(s)', t, n;
    END IF;

    EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I FOREIGN KEY (%I) REFERENCES %I(id) ON DELETE CASCADE',
                   t, t || '_' || c || '_fkey', c, ref);
    RAISE NOTICE '%: added %_%_fkey -> % ON DELETE CASCADE', t, t, c, ref;
  END LOOP;
END $$;

COMMIT;

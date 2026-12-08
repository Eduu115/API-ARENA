-- Normalize displayed profile badges: the "displayed" selection is an attribute
-- of an owned badge, not a JSON array on users. Run once on the live container;
-- idempotent. Backfills from users.displayed_profile_badges, then that column is
-- left orphaned; alter-users-drop-displayed-profile-badges.sql drops it.
ALTER TABLE user_profile_badges ADD COLUMN IF NOT EXISTS displayed BOOLEAN NOT NULL DEFAULT FALSE;

-- The backfill only runs while the old column exists: after the contract step
-- (alter-users-drop-displayed-profile-badges.sql) or on a fresh init-db.sql there is
-- nothing to copy, and re-running this file must not fail.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns
             WHERE table_name = 'users' AND column_name = 'displayed_profile_badges') THEN
    UPDATE user_profile_badges upb
    SET displayed = TRUE
    FROM users u,
         profile_badge_definitions d,
         LATERAL json_array_elements_text(
             COALESCE(NULLIF(u.displayed_profile_badges, ''), '[]')::json
         ) AS elem(code)
    WHERE upb.user_id = u.id
      AND upb.badge_id = d.id
      AND d.code = elem.code;
  END IF;
END $$;

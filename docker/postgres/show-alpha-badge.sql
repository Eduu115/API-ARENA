-- Run ONCE on the live database, together with the release that keeps the alpha open.
-- 1) Badges used to be granted hidden, so the accounts that already own ALPHA do not show it.
--    Running it again would show it to users who have hidden it since.
-- 2) The achievement text still mentions the old July 2026 cut-off; the seed does not update existing rows.
BEGIN;

UPDATE user_profile_badges upb
SET displayed = TRUE
FROM profile_badge_definitions d
WHERE d.id = upb.badge_id
  AND d.code = 'ALPHA'
  AND NOT upb.displayed
  AND (SELECT count(*) FROM user_profile_badges x WHERE x.user_id = upb.user_id AND x.displayed) < 5;

UPDATE achievement_definitions
SET description = 'Account opened during the alpha.'
WHERE code = 'ALPHA_WAVE';

COMMIT;

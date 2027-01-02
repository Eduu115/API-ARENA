-- Rollback of update-roadmap-dates.sql.
BEGIN;
UPDATE roadmap_phases p
SET target_label = v.label, position = v.position, updated_at = NOW()
FROM (VALUES
    ('present-python',   'Now',   7),
    ('multiplayer',      'Next',  8),
    ('academy',          'Later', 9),
    ('new-technologies', 'Later', 10)
) AS v(slug, label, position)
WHERE p.slug = v.slug;
COMMIT;

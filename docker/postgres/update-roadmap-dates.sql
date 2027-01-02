-- Roadmap with estimated dates instead of "Now / Next", and New technologies before Academy.
-- Idempotent: plain UPDATEs keyed by phase slug. Rollback: rollback-roadmap-dates.sql.
--
-- docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--   < docker/postgres/update-roadmap-dates.sql

BEGIN;
UPDATE roadmap_phases p
SET target_label = v.label, position = v.position, updated_at = NOW()
FROM (VALUES
    ('present-python',   'Jan 2027',     7),
    ('multiplayer',      'Feb 2027',     8),
    ('new-technologies', 'May–Jul 2027', 9),
    ('academy',          'Later',       10)
) AS v(slug, label, position)
WHERE p.slug = v.slug;
COMMIT;

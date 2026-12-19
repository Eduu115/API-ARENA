-- Roadmap item "the-arena / ai-review": the AI review no longer scores (PR #141),
-- so its title stops advertising "800 technical + 200 AI".
-- Idempotent: plain UPDATEs keyed by natural keys (phase slug, item slug, locale).
-- Safe to run twice. Rollback: rollback-roadmap-ai-review-tips.sql.
--
-- docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--   < docker/postgres/seed-roadmap-ai-review-tips.sql

BEGIN;

UPDATE roadmap_item_translations t
SET title = CASE t.locale
        WHEN 'es' THEN 'Consejos automáticos tras cada entrega (no puntúan)'
        WHEN 'en' THEN 'Automatic tips after every submission (not scored)'
    END
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE t.item_id = i.id
  AND p.slug = 'the-arena'
  AND i.slug = 'ai-review'
  AND t.locale IN ('es', 'en');

COMMIT;

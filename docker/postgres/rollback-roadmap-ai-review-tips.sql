-- Rollback of seed-roadmap-ai-review-tips.sql: restores the previous item titles.

BEGIN;

UPDATE roadmap_item_translations t
SET title = CASE t.locale
        WHEN 'es' THEN 'Revisión con IA (800 técnico + 200 IA)'
        WHEN 'en' THEN 'AI code review (800 technical + 200 AI score)'
    END
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE t.item_id = i.id
  AND p.slug = 'the-arena'
  AND i.slug = 'ai-review'
  AND t.locale IN ('es', 'en');

COMMIT;

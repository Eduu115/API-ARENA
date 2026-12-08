-- B02 (docs/DB-ARCHITECTURE-PLAN.md), expand step 2 of 2: copy
-- challenges.required_endpoints into challenge_required_endpoints (+ attrs).
-- Reads the JSONB column; never updates or deletes it.
--
-- Order: create-challenge-required-endpoints.sql -> deploy challenge-service
-- (dual-write) -> this script. Take a verified backup first (scripts/db-backup.sh).
--
--   docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < docker/postgres/alter-challenge-required-endpoints-backfill.sql
--
-- Idempotent: rows that already exist (an earlier run, or challenge-service
-- dual-write) are kept, after checking they still match the JSON.
-- It aborts, and changes nothing, when:
--   * a value is not {"items":[...]}, a bare array, or null;
--   * an item is not an object, has no valid method/path, or has a nested value;
--   * an existing row disagrees with the JSON (method/path) or has no JSON item;
--   * after the insert, a challenge's rows do not rebuild exactly its JSON items.
-- Rollback: rollback-challenge-required-endpoints.sql (the JSON column is untouched).

BEGIN;

-- Hold off challenge writes (and dual-write) for the few milliseconds this takes,
-- so every check below compares against one stable snapshot. Reads still work.
SET LOCAL lock_timeout = '5s';
LOCK TABLE challenges, challenge_required_endpoints, challenge_required_endpoint_attrs
    IN SHARE ROW EXCLUSIVE MODE;

-- Gate 1: the column holds {"items":[...]} (or {}), a bare array, or null.
DO $$
DECLARE
    bad TEXT;
BEGIN
    SELECT string_agg(c.id::text, ', ' ORDER BY c.id) INTO bad
    FROM challenges c
    WHERE c.required_endpoints IS NOT NULL
      AND CASE jsonb_typeof(c.required_endpoints)
              WHEN 'array' THEN FALSE
              WHEN 'null'  THEN FALSE
              WHEN 'object' THEN
                  EXISTS (SELECT 1 FROM jsonb_object_keys(c.required_endpoints) k WHERE k <> 'items')
                  OR (c.required_endpoints ? 'items'
                      AND jsonb_typeof(c.required_endpoints -> 'items') <> 'array')
              ELSE TRUE
          END;
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'B02 backfill aborted: unsupported required_endpoints shape on challenge ids %', bad;
    END IF;
END $$;

-- Every item, with its 0-based position in the list.
CREATE TEMP TABLE b02_items ON COMMIT DROP AS
SELECT c.id AS challenge_id,
       (t.ord - 1)::int AS position,
       t.item
FROM challenges c
CROSS JOIN LATERAL jsonb_array_elements(
    CASE jsonb_typeof(c.required_endpoints)
        WHEN 'array'  THEN c.required_endpoints
        WHEN 'object' THEN COALESCE(c.required_endpoints -> 'items', '[]'::jsonb)
        ELSE '[]'::jsonb
    END
) WITH ORDINALITY AS t(item, ord)
WHERE c.required_endpoints IS NOT NULL;

-- Gate 2: every item fits the table (same rule as RequiredEndpointRows.java).
DO $$
DECLARE
    bad TEXT;
BEGIN
    SELECT string_agg(format('challenge %s item %s', i.challenge_id, i.position), ', '
                      ORDER BY i.challenge_id, i.position) INTO bad
    FROM b02_items i
    WHERE CASE WHEN jsonb_typeof(i.item) <> 'object' THEN TRUE
               ELSE jsonb_typeof(i.item -> 'method') IS DISTINCT FROM 'string'
                 OR (i.item ->> 'method') NOT IN ('GET','POST','PUT','PATCH','DELETE','HEAD','OPTIONS','WS','WEBSOCKET')
                 OR jsonb_typeof(i.item -> 'path') IS DISTINCT FROM 'string'
                 OR length(i.item ->> 'path') > 500
                 OR EXISTS (SELECT 1 FROM jsonb_each(i.item) kv
                            WHERE jsonb_typeof(kv.value) NOT IN ('string', 'number', 'boolean', 'null')
                               OR length(kv.key) > 100)
          END;
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'B02 backfill aborted: item does not fit challenge_required_endpoints: %', bad;
    END IF;
END $$;

-- Typed columns. A known key whose value does not fit its column goes to attrs.
CREATE TEMP TABLE b02_rows ON COMMIT DROP AS
SELECT i.challenge_id,
       i.position,
       i.item,
       i.item ->> 'method' AS http_method,
       i.item ->> 'path'   AS path,
       CASE WHEN jsonb_typeof(i.item -> 'expectStatus') = 'number'
                 AND (i.item ->> 'expectStatus') ~ '^[0-9]{3}$'
                 AND (i.item ->> 'expectStatus')::int BETWEEN 100 AND 599
            THEN (i.item ->> 'expectStatus')::int END AS expect_status,
       CASE WHEN jsonb_typeof(i.item -> 'description') = 'string'
            THEN i.item ->> 'description' END AS description,
       CASE WHEN jsonb_typeof(i.item -> 'body') = 'string' THEN 'body'
            WHEN jsonb_typeof(i.item -> 'jsonBody') = 'string' THEN 'jsonBody' END AS request_body_key
FROM b02_items i;

-- Gate 3: rows already present (dual-write or an earlier run) must match the JSON.
DO $$
DECLARE
    bad TEXT;
BEGIN
    SELECT string_agg(format('challenge %s position %s', e.challenge_id, e.position), ', '
                      ORDER BY e.challenge_id, e.position) INTO bad
    FROM challenge_required_endpoints e
    LEFT JOIN b02_rows r ON r.challenge_id = e.challenge_id AND r.position = e.position
    WHERE r.challenge_id IS NULL
       OR e.http_method <> r.http_method
       OR e.path <> r.path;
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'B02 backfill aborted: existing rows disagree with required_endpoints: %', bad;
    END IF;
END $$;

-- Insert the missing rows; attrs only for the rows inserted by this statement.
WITH inserted AS (
    INSERT INTO challenge_required_endpoints
        (challenge_id, position, http_method, path, expect_status, description,
         request_body, request_body_key)
    SELECT r.challenge_id, r.position, r.http_method, r.path, r.expect_status, r.description,
           CASE WHEN r.request_body_key IS NOT NULL THEN r.item ->> r.request_body_key END,
           r.request_body_key
    FROM b02_rows r
    ORDER BY r.challenge_id, r.position
    ON CONFLICT (challenge_id, position) DO NOTHING
    RETURNING id, challenge_id, position
)
INSERT INTO challenge_required_endpoint_attrs (endpoint_id, attr_key, attr_value)
SELECT ins.id, kv.key, kv.value::text
FROM inserted ins
JOIN b02_rows r ON r.challenge_id = ins.challenge_id AND r.position = ins.position
CROSS JOIN LATERAL jsonb_each(r.item) kv
WHERE kv.key NOT IN ('method', 'path')
  AND NOT (kv.key = 'expectStatus' AND r.expect_status IS NOT NULL)
  AND NOT (kv.key = 'description' AND r.description IS NOT NULL)
  AND kv.key IS DISTINCT FROM r.request_body_key
ON CONFLICT (endpoint_id, attr_key) DO NOTHING;

-- Check 1: per challenge, row count equals the JSON item count (0 for null / empty).
DO $$
DECLARE
    bad TEXT;
BEGIN
    SELECT string_agg(format('challenge %s: json %s rows %s', c.id, COALESCE(s.n, 0), COALESCE(t.n, 0)), ', '
                      ORDER BY c.id) INTO bad
    FROM challenges c
    LEFT JOIN (SELECT challenge_id, count(*) AS n FROM b02_items GROUP BY challenge_id) s
           ON s.challenge_id = c.id
    LEFT JOIN (SELECT challenge_id, count(*) AS n FROM challenge_required_endpoints GROUP BY challenge_id) t
           ON t.challenge_id = c.id
    WHERE COALESCE(s.n, 0) <> COALESCE(t.n, 0);
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'B02 backfill aborted: count mismatch: %', bad;
    END IF;
END $$;

-- Check 2: each row (+ its attrs) rebuilds exactly the JSON item at that position.
DO $$
DECLARE
    bad TEXT;
BEGIN
    SELECT string_agg(format('challenge %s position %s', i.challenge_id, i.position), ', '
                      ORDER BY i.challenge_id, i.position) INTO bad
    FROM b02_items i
    LEFT JOIN challenge_required_endpoints e
           ON e.challenge_id = i.challenge_id AND e.position = i.position
    WHERE e.id IS NULL
       OR i.item IS DISTINCT FROM (
            jsonb_build_object('method', e.http_method, 'path', e.path)
            || CASE WHEN e.expect_status IS NOT NULL
                    THEN jsonb_build_object('expectStatus', e.expect_status) ELSE '{}'::jsonb END
            || CASE WHEN e.description IS NOT NULL
                    THEN jsonb_build_object('description', e.description) ELSE '{}'::jsonb END
            || CASE WHEN e.request_body_key IS NOT NULL
                    THEN jsonb_build_object(e.request_body_key, e.request_body) ELSE '{}'::jsonb END
            || COALESCE((SELECT jsonb_object_agg(a.attr_key, a.attr_value::jsonb)
                         FROM challenge_required_endpoint_attrs a
                         WHERE a.endpoint_id = e.id), '{}'::jsonb)
          );
    IF bad IS NOT NULL THEN
        RAISE EXCEPTION 'B02 backfill aborted: rows do not rebuild the JSON items: %', bad;
    END IF;
END $$;

DO $$
DECLARE
    n_challenges INT;
    n_items      INT;
    n_rows       INT;
    n_attrs      INT;
BEGIN
    SELECT count(DISTINCT challenge_id), count(*) INTO n_challenges, n_items FROM b02_items;
    SELECT count(*) INTO n_rows FROM challenge_required_endpoints;
    SELECT count(*) INTO n_attrs FROM challenge_required_endpoint_attrs;
    RAISE NOTICE 'B02 backfill ok: % challenges with items, % JSON items, % endpoint rows, % attr rows',
        n_challenges, n_items, n_rows, n_attrs;
END $$;

COMMIT;

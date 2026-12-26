-- What the grader sends and expects in the two challenges that chain requests
-- (url-shortener, jwt-auth-flow). Without it, POST /api/shorten gets a generic body and
-- a correct login is failed for answering 200 instead of 201.
-- {refreshToken} is filled by testing-service with the value an earlier response returned.
--
-- Order: deploy testing-service first, then this script. Verified backup before.
--
--   docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < docker/postgres/alter-challenge-endpoint-expectations.sql
--
-- Idempotent. Only fills endpoints that have no expectation yet, in the rows and in the JSON copy.
-- Rollback: rollback-challenge-endpoint-expectations.sql

BEGIN;
SET LOCAL lock_timeout = '5s';

CREATE TEMP TABLE expectation (slug TEXT, http_method TEXT, path TEXT, expect_status INT, body TEXT) ON COMMIT DROP;
INSERT INTO expectation VALUES
    ('url-shortener', 'POST', '/api/shorten',      201, '{"url":"https://example.com/a/long/path"}'),
    ('url-shortener', 'GET',  '/{code}',           301, NULL),
    ('jwt-auth-flow', 'POST', '/api/auth/login',   200, '{"username":"u","email":"u@test.dev","password":"Arena2025!Aa"}'),
    ('jwt-auth-flow', 'POST', '/api/auth/refresh', 200, '{"refreshToken":"{refreshToken}"}');

UPDATE challenge_required_endpoints e
SET expect_status = x.expect_status,
    request_body = x.body,
    request_body_key = CASE WHEN x.body IS NOT NULL THEN 'jsonBody' END
FROM expectation x
JOIN challenges c ON c.slug = x.slug
WHERE e.challenge_id = c.id AND e.http_method = x.http_method AND e.path = x.path
  AND e.expect_status IS NULL AND e.request_body IS NULL;

UPDATE challenges c
SET required_endpoints = jsonb_build_object('items', (
    SELECT jsonb_agg(
        CASE WHEN x.slug IS NULL OR t.item ? 'expectStatus' OR t.item ? 'jsonBody' OR t.item ? 'body' THEN t.item
             ELSE t.item || jsonb_strip_nulls(jsonb_build_object('expectStatus', x.expect_status, 'jsonBody', x.body))
        END ORDER BY t.ord)
    FROM jsonb_array_elements(c.required_endpoints -> 'items') WITH ORDINALITY t(item, ord)
    LEFT JOIN expectation x
        ON x.slug = c.slug AND x.http_method = t.item ->> 'method' AND x.path = t.item ->> 'path'))
WHERE c.slug IN (SELECT slug FROM expectation)
  AND jsonb_typeof(c.required_endpoints -> 'items') = 'array';

COMMIT;

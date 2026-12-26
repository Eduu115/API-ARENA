-- Undoes alter-challenge-endpoint-expectations.sql: both challenges go back to having no
-- expected status or request body (none of their endpoints had one before).

BEGIN;
SET LOCAL lock_timeout = '5s';

UPDATE challenge_required_endpoints e
SET expect_status = NULL, request_body = NULL, request_body_key = NULL
FROM challenges c
WHERE c.id = e.challenge_id AND c.slug IN ('url-shortener', 'jwt-auth-flow');

UPDATE challenges c
SET required_endpoints = jsonb_build_object('items', (
    SELECT jsonb_agg(t.item - 'expectStatus' - 'jsonBody' ORDER BY t.ord)
    FROM jsonb_array_elements(c.required_endpoints -> 'items') WITH ORDINALITY t(item, ord)))
WHERE c.slug IN ('url-shortener', 'jwt-auth-flow')
  AND jsonb_typeof(c.required_endpoints -> 'items') = 'array';

COMMIT;

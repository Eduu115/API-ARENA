-- B02 (docs/DB-ARCHITECTURE-PLAN.md), expand step 1 of 2: empty tables for
-- challenges.required_endpoints. Creates the tables only; it copies no data.
-- The JSONB column stays and stays authoritative: challenge-service dual-writes
-- both, and reads the rows only for a challenge that has them.
--
-- Run this BEFORE deploying the challenge-service build that maps these tables:
-- that build boots with ddl-auto=validate and refuses to start without them.
-- The running (older) challenge-service ignores them, so this is safe first.
--
--   docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < docker/postgres/create-challenge-required-endpoints.sql
--
-- Then deploy, then alter-challenge-required-endpoints-backfill.sql.
-- Idempotent. Rollback: rollback-challenge-required-endpoints.sql.
--
-- One row per item of required_endpoints.items, in list order (position is
-- 0-based). request_body holds the item's "body" or "jsonBody" string and
-- request_body_key says which of the two keys it came from, so the API can
-- return the same key it was given.
-- challenge_required_endpoint_attrs keeps every other key of an item (and a
-- known key whose value does not fit its typed column) so nothing is lost.
-- attr_value is the JSON text of a scalar value ("x", 1, true, null), which
-- keeps the value's type; nested objects or arrays are never stored there.

BEGIN;

CREATE TABLE IF NOT EXISTS challenge_required_endpoints (
    id               BIGSERIAL PRIMARY KEY,
    challenge_id     BIGINT NOT NULL REFERENCES challenges(id) ON DELETE CASCADE,
    position         INTEGER NOT NULL CHECK (position >= 0),
    http_method      VARCHAR(16) NOT NULL,
    path             VARCHAR(500) NOT NULL,
    expect_status    INTEGER,
    description      TEXT,
    request_body     TEXT,
    request_body_key VARCHAR(8),
    CONSTRAINT uq_challenge_required_endpoints_pos UNIQUE (challenge_id, position),
    CONSTRAINT ck_challenge_required_endpoints_method CHECK (
        http_method IN ('GET','POST','PUT','PATCH','DELETE','HEAD','OPTIONS','WS','WEBSOCKET')
    ),
    CONSTRAINT ck_challenge_required_endpoints_status CHECK (
        expect_status IS NULL OR (expect_status BETWEEN 100 AND 599)
    ),
    CONSTRAINT ck_challenge_required_endpoints_body_key CHECK (
        (request_body IS NULL AND request_body_key IS NULL)
        OR (request_body IS NOT NULL AND request_body_key IN ('body','jsonBody'))
    )
);

CREATE INDEX IF NOT EXISTS idx_challenge_required_endpoints_challenge
    ON challenge_required_endpoints (challenge_id, position);

CREATE TABLE IF NOT EXISTS challenge_required_endpoint_attrs (
    id           BIGSERIAL PRIMARY KEY,
    endpoint_id  BIGINT NOT NULL REFERENCES challenge_required_endpoints(id) ON DELETE CASCADE,
    attr_key     VARCHAR(100) NOT NULL,
    attr_value   TEXT NOT NULL,
    CONSTRAINT uq_challenge_required_endpoint_attrs UNIQUE (endpoint_id, attr_key)
);

COMMIT;

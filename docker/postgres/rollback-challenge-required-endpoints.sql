-- Rollback for create-challenge-required-endpoints.sql and
-- alter-challenge-required-endpoints-backfill.sql (B02).
-- Drops the two new tables only. challenges.required_endpoints is NOT touched:
-- it is still written on every save, so no endpoint list is lost.
--
-- Redeploy the previous challenge-service image FIRST: the B02 build boots with
-- ddl-auto=validate and fails without these tables.
--
--   docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
--     < docker/postgres/rollback-challenge-required-endpoints.sql

BEGIN;

DROP TABLE IF EXISTS challenge_required_endpoint_attrs;
DROP TABLE IF EXISTS challenge_required_endpoints;

COMMIT;

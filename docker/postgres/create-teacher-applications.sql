-- Teacher access applications (/:locale/teacher/apply) and the codes that verify the
-- institutional email. Owned by auth-service. Additive only: two new tables.
-- Idempotent and safe to re-run.
--
-- Maintainer (live database — take a verified backup first, scripts/db-backup.sh):
--   docker exec -i apiarena-postgres psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
--     < docker/postgres/create-teacher-applications.sql
--
-- Order: run this BEFORE (or right after) deploying the new auth-service. The old binary
-- never reads these tables, so running it first is harmless. If auth-service starts first,
-- Hibernate (ddl-auto=update) creates bare tables without FKs/CHECKs/partial index; the
-- DO block below adds whatever is missing, so either order ends in the same schema.
--
-- Rehearsal: scripts/db-restore-test.sh, then the same command with -d apiarena_migration_test.

BEGIN;

CREATE TABLE IF NOT EXISTS teacher_applications (
    id                              BIGSERIAL    PRIMARY KEY,
    user_id                         BIGINT       NOT NULL,
    status                          VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    institution_name                VARCHAR(150) NOT NULL,
    institutional_email             VARCHAR(100) NOT NULL,
    institutional_email_verified_at TIMESTAMP    NOT NULL,
    personal_email                  VARCHAR(100) NOT NULL,
    subject                         VARCHAR(150),
    message                         VARCHAR(1000),
    rejection_reason                VARCHAR(500),
    reviewed_by_user_id             BIGINT,
    reviewed_at                     TIMESTAMP,
    created_at                      TIMESTAMP    NOT NULL DEFAULT NOW(),
    updated_at                      TIMESTAMP    NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_teacher_applications_user
        FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT fk_teacher_applications_reviewer
        FOREIGN KEY (reviewed_by_user_id) REFERENCES users(id) ON DELETE SET NULL,
    CONSTRAINT ck_teacher_applications_status
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_teacher_applications_reviewed
        CHECK ((status = 'PENDING') = (reviewed_at IS NULL)),
    CONSTRAINT ck_teacher_applications_rejection_reason
        CHECK ((status = 'REJECTED') = (rejection_reason IS NOT NULL)),
    CONSTRAINT ck_teacher_applications_distinct_emails
        CHECK (lower(institutional_email) <> lower(personal_email))
);

CREATE TABLE IF NOT EXISTS teacher_application_email_codes (
    id          BIGSERIAL    PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    email       VARCHAR(100) NOT NULL,
    code_hash   VARCHAR(255) NOT NULL,
    expires_at  TIMESTAMP    NOT NULL,
    attempts    INTEGER      NOT NULL DEFAULT 0,
    consumed_at TIMESTAMP,
    created_at  TIMESTAMP    NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_teacher_application_email_codes_user
        FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT ck_teacher_application_email_codes_attempts
        CHECK (attempts >= 0)
);

-- Hibernate may have created the tables first (auth deployed before this script).
-- Add each named constraint and default that is missing.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_teacher_applications_user') THEN
        ALTER TABLE teacher_applications ADD CONSTRAINT fk_teacher_applications_user
            FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_teacher_applications_reviewer') THEN
        ALTER TABLE teacher_applications ADD CONSTRAINT fk_teacher_applications_reviewer
            FOREIGN KEY (reviewed_by_user_id) REFERENCES users(id) ON DELETE SET NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_teacher_applications_status') THEN
        ALTER TABLE teacher_applications ADD CONSTRAINT ck_teacher_applications_status
            CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_teacher_applications_reviewed') THEN
        ALTER TABLE teacher_applications ADD CONSTRAINT ck_teacher_applications_reviewed
            CHECK ((status = 'PENDING') = (reviewed_at IS NULL));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_teacher_applications_rejection_reason') THEN
        ALTER TABLE teacher_applications ADD CONSTRAINT ck_teacher_applications_rejection_reason
            CHECK ((status = 'REJECTED') = (rejection_reason IS NOT NULL));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_teacher_applications_distinct_emails') THEN
        ALTER TABLE teacher_applications ADD CONSTRAINT ck_teacher_applications_distinct_emails
            CHECK (lower(institutional_email) <> lower(personal_email));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_teacher_application_email_codes_user') THEN
        ALTER TABLE teacher_application_email_codes ADD CONSTRAINT fk_teacher_application_email_codes_user
            FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_teacher_application_email_codes_attempts') THEN
        ALTER TABLE teacher_application_email_codes ADD CONSTRAINT ck_teacher_application_email_codes_attempts
            CHECK (attempts >= 0);
    END IF;
END $$;

ALTER TABLE teacher_applications ALTER COLUMN status SET DEFAULT 'PENDING';
ALTER TABLE teacher_applications ALTER COLUMN created_at SET DEFAULT NOW();
ALTER TABLE teacher_applications ALTER COLUMN updated_at SET DEFAULT NOW();
ALTER TABLE teacher_application_email_codes ALTER COLUMN attempts SET DEFAULT 0;
ALTER TABLE teacher_application_email_codes ALTER COLUMN created_at SET DEFAULT NOW();

-- One open application per user. Rejected or approved rows do not block a new one.
CREATE UNIQUE INDEX IF NOT EXISTS uq_teacher_applications_one_pending
    ON teacher_applications (user_id) WHERE status = 'PENDING';

CREATE INDEX IF NOT EXISTS idx_teacher_applications_user
    ON teacher_applications (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_teacher_applications_status
    ON teacher_applications (status, created_at);

CREATE INDEX IF NOT EXISTS idx_teacher_application_email_codes_user
    ON teacher_application_email_codes (user_id, created_at DESC);

COMMIT;

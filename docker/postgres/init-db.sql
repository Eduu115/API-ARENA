-- ===========================================
-- APIArena Database Initialization Script
-- ===========================================

-- Extensiones
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS "pgcrypto";

-- ===========================================
-- Tabla: users
-- ===========================================
CREATE TABLE IF NOT EXISTS users (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(50) UNIQUE NOT NULL,
    email VARCHAR(100) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL DEFAULT 'STUDENT',
    avatar_url VARCHAR(500),
    bio TEXT,
    github_username VARCHAR(100),
    rating INTEGER NOT NULL DEFAULT 1000,
    level INTEGER NOT NULL DEFAULT 1,
    experience_points INTEGER NOT NULL DEFAULT 0,
    total_challenges_completed INTEGER NOT NULL DEFAULT 0,
    total_tests_passed INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP NOT NULL DEFAULT NOW(),
    last_login TIMESTAMP,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    email_verified BOOLEAN NOT NULL DEFAULT FALSE,
    email_verification_token VARCHAR(64) UNIQUE,
    email_verification_expires_at TIMESTAMP
);

ALTER TABLE users ADD COLUMN IF NOT EXISTS beta_legacy BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE users ADD COLUMN IF NOT EXISTS total_development_seconds BIGINT NOT NULL DEFAULT 0;
ALTER TABLE users ADD COLUMN IF NOT EXISTS total_browsing_seconds BIGINT NOT NULL DEFAULT 0;
ALTER TABLE users ADD COLUMN IF NOT EXISTS new_challenge_email_alerts BOOLEAN NOT NULL DEFAULT FALSE;
-- GDPR/LOPDGDD: +14 age gate and proof of consent (Privacy Policy / Terms)
ALTER TABLE users ADD COLUMN IF NOT EXISTS date_of_birth DATE;
ALTER TABLE users ADD COLUMN IF NOT EXISTS privacy_consent_at TIMESTAMP;
ALTER TABLE users ADD COLUMN IF NOT EXISTS privacy_consent_version VARCHAR(20);
-- Password recovery tokens
ALTER TABLE users ADD COLUMN IF NOT EXISTS password_reset_token VARCHAR(64) UNIQUE;
ALTER TABLE users ADD COLUMN IF NOT EXISTS password_reset_expires_at TIMESTAMP;
ALTER TABLE users ADD COLUMN IF NOT EXISTS last_seen_at TIMESTAMP;
UPDATE users SET last_seen_at = COALESCE(last_login, updated_at, created_at) WHERE last_seen_at IS NULL;
ALTER TABLE users ADD COLUMN IF NOT EXISTS password_changed_at TIMESTAMP;
ALTER TABLE users ADD COLUMN IF NOT EXISTS last_password_reminder_sent_at TIMESTAMP;
UPDATE users SET password_changed_at = created_at WHERE password_changed_at IS NULL;
ALTER TABLE users ADD COLUMN IF NOT EXISTS preferred_locale VARCHAR(5) NOT NULL DEFAULT 'en';

-- TOTP secret stays on users (dual-write). Methods live in user_two_factor_methods.
ALTER TABLE users ADD COLUMN IF NOT EXISTS totp_secret VARCHAR(64);
ALTER TABLE users ADD COLUMN IF NOT EXISTS totp_enabled BOOLEAN NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS user_two_factor_methods (
    id         BIGSERIAL PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    method     VARCHAR(16) NOT NULL,
    enabled    BOOLEAN     NOT NULL DEFAULT FALSE,
    is_primary BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP   NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_user_two_factor_methods_user_method UNIQUE (user_id, method),
    CONSTRAINT ck_user_two_factor_methods_method CHECK (method IN ('TOTP', 'EMAIL'))
);

CREATE TABLE IF NOT EXISTS two_factor_email_codes (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code_hash   VARCHAR(255) NOT NULL,
    purpose     VARCHAR(16)  NOT NULL,
    expires_at  TIMESTAMP    NOT NULL,
    attempts    INTEGER      NOT NULL DEFAULT 0,
    consumed_at TIMESTAMP,
    created_at  TIMESTAMP    NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_two_factor_email_codes_purpose CHECK (purpose IN ('LOGIN', 'ENABLE', 'DISABLE'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_user_two_factor_methods_one_primary
    ON user_two_factor_methods (user_id) WHERE is_primary;

CREATE INDEX IF NOT EXISTS idx_two_factor_email_codes_user_purpose
    ON two_factor_email_codes (user_id, purpose, created_at DESC);

INSERT INTO user_two_factor_methods (user_id, method, enabled, is_primary, created_at)
SELECT u.id, 'TOTP', TRUE, TRUE, NOW()
FROM users u
WHERE u.totp_enabled = TRUE
ON CONFLICT (user_id, method) DO NOTHING;

-- ===========================================
-- Tabla: refresh_tokens
-- ===========================================
CREATE TABLE IF NOT EXISTS refresh_tokens (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token VARCHAR(500) UNIQUE NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    is_revoked BOOLEAN NOT NULL DEFAULT FALSE
);

-- ===========================================
-- Tabla: categories
-- ===========================================
CREATE TABLE IF NOT EXISTS categories (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(100) UNIQUE NOT NULL,
    slug VARCHAR(100) UNIQUE NOT NULL,
    description TEXT,
    icon VARCHAR(50),
    color VARCHAR(20),
    display_order INTEGER DEFAULT 0,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

-- ===========================================
-- Tabla: challenges
-- ===========================================
CREATE TABLE IF NOT EXISTS challenges (
    id BIGSERIAL PRIMARY KEY,
    title VARCHAR(200) NOT NULL,
    slug VARCHAR(200) UNIQUE NOT NULL,
    description TEXT NOT NULL,
    difficulty VARCHAR(20) NOT NULL,
    category_id BIGINT NOT NULL REFERENCES categories(id),
    max_score INTEGER NOT NULL DEFAULT 1000,
    time_limit_minutes INTEGER NOT NULL DEFAULT 60,
    
    required_endpoints JSONB,
    required_status_codes JSONB,
    required_headers JSONB,
    test_suite JSONB,
    performance_requirements JSONB,
    design_criteria JSONB,
    
    created_by BIGINT REFERENCES users(id),
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP NOT NULL DEFAULT NOW(),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    featured BOOLEAN NOT NULL DEFAULT FALSE,
    
    times_attempted INTEGER NOT NULL DEFAULT 0,
    times_completed INTEGER NOT NULL DEFAULT 0,
    average_score DECIMAL(5,2) DEFAULT 0,
    
    origin VARCHAR(20) NOT NULL DEFAULT 'LEGACY',
    xp_reward INTEGER NOT NULL DEFAULT 200,
    
    hints JSONB,
    solution_explanation TEXT,
    learning_objectives JSONB
);

-- ===========================================
-- Tabla: challenge_required_endpoints (B02, docs/DB-ARCHITECTURE-PLAN.md)
-- One row per item of challenges.required_endpoints.items, in list order.
-- The JSONB column stays (expand step); see create-challenge-required-endpoints.sql.
-- ===========================================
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

-- ===========================================
-- Tabla: teacher_groups
-- ===========================================
CREATE TABLE IF NOT EXISTS teacher_groups (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    description TEXT,
    teacher_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP NOT NULL DEFAULT NOW()
);

ALTER TABLE teacher_groups ADD COLUMN IF NOT EXISTS co_teacher_id BIGINT REFERENCES users(id) ON DELETE SET NULL;

-- ===========================================
-- Tabla: teacher_group_members
-- ===========================================
CREATE TABLE IF NOT EXISTS teacher_group_members (
    id BIGSERIAL PRIMARY KEY,
    group_id BIGINT NOT NULL REFERENCES teacher_groups(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    added_at TIMESTAMP NOT NULL DEFAULT NOW(),
    UNIQUE(group_id, user_id)
);

-- ===========================================
-- Tabla: teacher_applications (solicitudes de rol TEACHER) + códigos del email institucional
-- Misma DDL que create-teacher-applications.sql.
-- ===========================================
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

-- One open application per user. Rejected or approved rows do not block a new one.
CREATE UNIQUE INDEX IF NOT EXISTS uq_teacher_applications_one_pending
    ON teacher_applications (user_id) WHERE status = 'PENDING';

CREATE INDEX IF NOT EXISTS idx_teacher_applications_user
    ON teacher_applications (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_teacher_applications_status
    ON teacher_applications (status, created_at);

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

CREATE INDEX IF NOT EXISTS idx_teacher_application_email_codes_user
    ON teacher_application_email_codes (user_id, created_at DESC);

-- ===========================================
-- Tabla: friendships (social graph; pair stored with user_low_id < user_high_id)
-- ===========================================
CREATE TABLE IF NOT EXISTS friendships (
    id BIGSERIAL PRIMARY KEY,
    user_low_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    user_high_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    requested_by_user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP,
    CHECK (user_low_id < user_high_id),
    UNIQUE(user_low_id, user_high_id)
);

CREATE INDEX IF NOT EXISTS idx_friendships_user_low ON friendships(user_low_id);
CREATE INDEX IF NOT EXISTS idx_friendships_user_high ON friendships(user_high_id);
CREATE INDEX IF NOT EXISTS idx_friendships_status ON friendships(status);

-- ===========================================
-- Tabla: sandbox_executions
-- ===========================================
CREATE TABLE IF NOT EXISTS sandbox_executions (
    id BIGSERIAL PRIMARY KEY,
    submission_id BIGINT NOT NULL,
    container_id VARCHAR(200),
    image_name VARCHAR(200),
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    exposed_port INTEGER,
    build_logs TEXT,
    runtime_logs TEXT,
    error_message TEXT,
    cpu_limit DOUBLE PRECISION,
    memory_limit VARCHAR(20),
    timeout_seconds INTEGER,
    execution_time_ms BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    started_at TIMESTAMP,
    finished_at TIMESTAMP
);

-- ===========================================
-- Tabla: leaderboard_entries
-- ===========================================
CREATE TABLE IF NOT EXISTS leaderboard_entries (
    id BIGSERIAL PRIMARY KEY,
    challenge_id BIGINT NOT NULL REFERENCES challenges(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    submission_id BIGINT NOT NULL,
    username VARCHAR(50) NOT NULL,
    score INTEGER NOT NULL DEFAULT 0,
    completion_time_seconds INTEGER,
    rank INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP,
    UNIQUE(challenge_id, user_id)
);

-- ===========================================
-- Tabla: submissions
-- ===========================================
CREATE TABLE IF NOT EXISTS submissions (
    id BIGSERIAL PRIMARY KEY,
    challenge_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    repository_url VARCHAR(500),
    zip_file_path VARCHAR(500),
    dockerfile TEXT,
    docker_image_hash VARCHAR(256),
    environment_vars JSONB,
    total_score DECIMAL(6,2),
    correctness_score DECIMAL(6,2),
    performance_score DECIMAL(6,2),
    design_score DECIMAL(6,2),
    ai_review_score DECIMAL(6,2),
    avg_response_ms INT,
    p95_response_ms INT,
    p99_response_ms INT,
    rps INT,
    total_requests INT,
    failed_requests INT,
    design_issues JSONB,
    endpoints_discovered JSONB,
    rest_compliance_score DECIMAL(6,2),
    ai_suggestions JSONB,
    build_logs TEXT,
    test_logs TEXT,
    error_message TEXT,
    replay_data JSONB,
    container_id VARCHAR(100),
    api_base_url VARCHAR(500),
    xp_earned INT,
    elo_change INT,
    previous_best_score DECIMAL(6,2),
    is_first_completion BOOLEAN,
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP,
    completed_at TIMESTAMP
);

ALTER TABLE submissions ADD COLUMN IF NOT EXISTS development_time_seconds INTEGER;
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS teacher_penalties JSONB DEFAULT '[]'::jsonb;
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS teacher_manual_grading BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS teacher_personal_note TEXT;
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS teacher_zone_notes JSONB DEFAULT '{}'::jsonb;
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS teacher_structured_feedback JSONB;
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS teacher_score_bonuses JSONB DEFAULT '[]'::jsonb;
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS pipeline_total_score DECIMAL(6,2);
ALTER TABLE submissions ADD COLUMN IF NOT EXISTS attempt_refunded BOOLEAN NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS replay_events (
    id BIGSERIAL PRIMARY KEY,
    submission_id BIGINT NOT NULL REFERENCES submissions(id) ON DELETE CASCADE,
    stage VARCHAR(40) NOT NULL,
    event_type VARCHAR(80) NOT NULL,
    severity VARCHAR(20) NOT NULL DEFAULT 'info',
    message TEXT,
    metadata JSONB,
    occurred_at TIMESTAMP NOT NULL DEFAULT NOW()
);

-- ===========================================
-- Indices
-- ===========================================
CREATE INDEX IF NOT EXISTS idx_users_email ON users(email);
CREATE INDEX IF NOT EXISTS idx_users_username ON users(username);
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_token ON refresh_tokens(token);
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user_id ON refresh_tokens(user_id);
CREATE INDEX IF NOT EXISTS idx_categories_slug ON categories(slug);
CREATE INDEX IF NOT EXISTS idx_categories_is_active ON categories(is_active);
CREATE INDEX IF NOT EXISTS idx_challenges_difficulty ON challenges(difficulty);
CREATE INDEX IF NOT EXISTS idx_challenges_category_id ON challenges(category_id);
CREATE INDEX IF NOT EXISTS idx_challenges_featured ON challenges(featured);
CREATE INDEX IF NOT EXISTS idx_challenges_slug ON challenges(slug);
CREATE INDEX IF NOT EXISTS idx_submissions_user_id ON submissions(user_id);
CREATE INDEX IF NOT EXISTS idx_submissions_challenge_id ON submissions(challenge_id);
CREATE INDEX IF NOT EXISTS idx_replay_events_submission_time ON replay_events(submission_id, occurred_at, id);
CREATE INDEX IF NOT EXISTS idx_sandbox_submission_id ON sandbox_executions(submission_id);
CREATE INDEX IF NOT EXISTS idx_sandbox_status ON sandbox_executions(status);
CREATE INDEX IF NOT EXISTS idx_leaderboard_challenge_rank ON leaderboard_entries(challenge_id, rank);
CREATE INDEX IF NOT EXISTS idx_leaderboard_user ON leaderboard_entries(user_id);
CREATE INDEX IF NOT EXISTS idx_teacher_groups_teacher_id ON teacher_groups(teacher_id);
CREATE INDEX IF NOT EXISTS idx_teacher_groups_co_teacher_id ON teacher_groups(co_teacher_id);
CREATE INDEX IF NOT EXISTS idx_teacher_group_members_group_id ON teacher_group_members(group_id);
CREATE INDEX IF NOT EXISTS idx_teacher_group_members_user_id ON teacher_group_members(user_id);

-- B01 hot-path indexes (create-hot-path-indexes.sql applies them concurrently on a live DB).
CREATE INDEX IF NOT EXISTS idx_submissions_user_created ON submissions(user_id, created_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_submissions_user_challenge_created ON submissions(user_id, challenge_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_submissions_challenge_status_completed ON submissions(challenge_id, status, completed_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_submissions_zip_retention ON submissions(created_at) WHERE zip_file_path IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_submissions_best_completed ON submissions(user_id, challenge_id, total_score DESC) WHERE status = 'COMPLETED';
CREATE INDEX IF NOT EXISTS idx_challenges_active_created ON challenges(created_at DESC) WHERE is_active = TRUE;
CREATE INDEX IF NOT EXISTS idx_challenges_active_difficulty ON challenges(difficulty, id) WHERE is_active = TRUE;
CREATE INDEX IF NOT EXISTS idx_challenges_active_category ON challenges(category_id, id) WHERE is_active = TRUE;
CREATE INDEX IF NOT EXISTS idx_challenges_active_featured ON challenges(id) WHERE is_active = TRUE AND featured = TRUE;
CREATE INDEX IF NOT EXISTS idx_challenges_author_created ON challenges(created_by, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_leaderboard_challenge_score ON leaderboard_entries(challenge_id, score DESC, completion_time_seconds ASC NULLS LAST);
CREATE INDEX IF NOT EXISTS idx_leaderboard_user_score ON leaderboard_entries(user_id, score DESC);
CREATE INDEX IF NOT EXISTS idx_users_student_elo ON users(rating DESC, experience_points DESC, id) WHERE role = 'STUDENT' AND is_active = TRUE;
CREATE INDEX IF NOT EXISTS idx_users_student_level ON users(level DESC, experience_points DESC, id) WHERE role = 'STUDENT' AND is_active = TRUE;

-- ===========================================
-- Seed: categorias
-- ===========================================
INSERT INTO categories (name, slug, description, icon, color, display_order) VALUES
  ('REST API Design', 'rest-api', 'Design and implement RESTful APIs following best practices, including proper HTTP methods, status codes, and resource naming conventions.', '', '#00D9FF', 1),
  ('CRUD Operations', 'crud', 'Master Create, Read, Update, and Delete operations with proper validation, error handling, and data persistence.', '', '#00FFA3', 2),
  ('Authentication', 'auth', 'Implement secure authentication systems using JWT, OAuth, sessions, and other modern authentication patterns.', '', '#FFB800', 3),
  ('Security', 'security', 'Learn about API security best practices, including input validation, SQL injection prevention, XSS protection, and secure data handling.', '', '#FF6B6B', 4),
  ('Performance', 'performance', 'Optimize API performance through caching strategies, query optimization, pagination, and efficient data processing.', '', '#B24BF3', 5),
  ('Caching', 'caching', 'Implement effective caching mechanisms using Redis, in-memory caches, and HTTP caching headers to improve response times.', '', '#00D9FF', 6),
  ('WebSockets', 'websockets', 'Build real-time bidirectional communication systems using WebSocket protocol for live updates and interactive features.', '', '#00FFA3', 7),
  ('Database', 'database', 'Work with SQL and NoSQL databases, design efficient schemas, write optimized queries, and handle transactions.', '', '#FFB800', 8),
  ('Microservices', 'microservices', 'Design and implement microservices architecture with service discovery, API gateways, and inter-service communication.', '', '#B24BF3', 9),
  ('Testing', 'testing', 'Write comprehensive unit tests, integration tests, and end-to-end tests to ensure API reliability and maintainability.', '', '#FF6B6B', 10)
ON CONFLICT (slug) DO NOTHING;

-- ===========================================
-- Seed: users (8 users)
-- All passwords = "Arena2025!" hashed with pgcrypto bf
-- ELO: 1000 base. Unranked if total_challenges_completed < 3.
-- ===========================================
INSERT INTO users (username, email, password_hash, role, bio, github_username, rating, level, experience_points, total_challenges_completed, total_tests_passed, last_login, is_active, email_verified) VALUES
  ('arclight',    'arclight@apiarena.dev',    crypt('Arena2025!', gen_salt('bf', 10)), 'STUDENT', 'Backend junkie. Rust by day, Java by night.',            'arclight-dev',   1380, 5, 3200, 8,  42, NOW() - interval '2 hours',   TRUE, TRUE),
  ('byterunner',  'byterunner@apiarena.dev',  crypt('Arena2025!', gen_salt('bf', 10)), 'STUDENT', 'Full-stack dev & competitive programmer.',               'byterunner99',   1120, 3, 1450, 4,  19, NOW() - interval '1 day',     TRUE, TRUE),
  ('profoak',     'profoak@apiarena.dev',     crypt('Arena2025!', gen_salt('bf', 10)), 'TEACHER', 'CS Professor — API design & distributed systems.',       'prof-oak',       1000, 1, 0,    0,  0,  NOW() - interval '5 hours',   TRUE, TRUE),
  ('sysop',       'sysop@apiarena.dev',       crypt('Arena2025!', gen_salt('bf', 10)), 'ADMIN',   'Platform administrator.',                                NULL,             1000, 1, 0,    0,  0,  NOW() - interval '30 minutes', TRUE, TRUE),
  ('nullpointer', 'nullpointer@apiarena.dev', crypt('Arena2025!', gen_salt('bf', 10)), 'STUDENT', 'Java enthusiast. Spring Boot is life.',                  'null-ptr',       1000, 1, 120,  1,  5,  NOW() - interval '3 days',    TRUE, TRUE),
  ('devmaria',    'devmaria@apiarena.dev',    crypt('Arena2025!', gen_salt('bf', 10)), 'STUDENT', 'Frontend turned backend. Learning APIs the hard way.',   'devmaria-code',  1250, 4, 2100, 6,  31, NOW() - interval '8 hours',   TRUE, TRUE),
  ('profsanchez', 'profsanchez@apiarena.dev', crypt('Arena2025!', gen_salt('bf', 10)), 'TEACHER', 'Software Engineering lecturer. Microservices & DevOps.', 'prof-sanchez',   1000, 1, 0,    0,  0,  NOW() - interval '2 days',    TRUE, TRUE),
  ('kodekat',     'kodekat@apiarena.dev',     crypt('Arena2025!', gen_salt('bf', 10)), 'STUDENT', 'Competitive coder. Top 1% or bust.',                     'kodekat42',      1000, 2, 400,  2,  11, NOW() - interval '12 hours',  TRUE, TRUE)
ON CONFLICT (username) DO NOTHING;

-- ===========================================
-- Seed: challenges  (12 challenges across categories)
-- category_id references: 1=rest-api, 2=crud, 3=auth, 4=security,
--   5=performance, 6=caching, 7=websockets, 8=database, 9=microservices, 10=testing
-- created_by = 3 (profoak) for teacher-authored, NULL for system
-- ===========================================
INSERT INTO challenges (title, slug, description, difficulty, category_id, max_score, time_limit_minutes, created_by, origin, featured, times_attempted, times_completed, average_score, xp_reward, required_endpoints, hints, learning_objectives) VALUES
(
  'Build a Bookstore API',
  'bookstore-api',
  'Design a RESTful API for a bookstore. Implement endpoints to list, create, update, and delete books. Each book has a title, author, ISBN, price, and stock count. Responses must use proper HTTP status codes and JSON payloads.',
  'EASY', 1, 1000, 45, 3, 'COMMUNITY', TRUE, 38, 22, 745.30, 150,
  '{"items":[{"method":"GET","path":"/api/books"},{"method":"GET","path":"/api/books/{id}"},{"method":"POST","path":"/api/books"},{"method":"PUT","path":"/api/books/{id}"},{"method":"DELETE","path":"/api/books/{id}"}]}',
  '{"items":["Start with the GET endpoints before moving to mutations","Use 201 Created for successful POST","Return 404 when a book is not found"]}',
  '{"items":["Understand RESTful resource naming","Use correct HTTP methods","Return appropriate status codes"]}'
),
(
  'Todo List CRUD',
  'todo-crud',
  'Implement a complete CRUD API for a todo list application. Support creating, reading, updating, and deleting tasks. Each task has a title, description, completed flag, and priority level (LOW, MEDIUM, HIGH).',
  'EASY', 2, 1000, 40, NULL, 'LEGACY', FALSE, 65, 45, 812.50, 150,
  '{"items":[{"method":"GET","path":"/api/todos"},{"method":"POST","path":"/api/todos"},{"method":"PUT","path":"/api/todos/{id}"},{"method":"DELETE","path":"/api/todos/{id}"},{"method":"PATCH","path":"/api/todos/{id}/complete"}]}',
  '{"items":["PATCH is ideal for partial updates like toggling completion","Validate that priority is one of the allowed values","Return the created resource in POST responses"]}',
  '{"items":["Implement full CRUD lifecycle","Handle validation errors","Use PATCH for partial updates"]}'
),
(
  'JWT Authentication Flow',
  'jwt-auth-flow',
  'Build an authentication API that supports user registration, login with JWT tokens, token refresh, and a protected /me endpoint. Passwords must be hashed. Access tokens expire in 15 minutes; refresh tokens in 7 days.',
  'MEDIUM', 3, 1000, 60, 3, 'COMMUNITY', TRUE, 29, 14, 680.00, 200,
  '{"items":[{"method":"POST","path":"/api/auth/register"},{"method":"POST","path":"/api/auth/login"},{"method":"POST","path":"/api/auth/refresh"},{"method":"GET","path":"/api/auth/me"}]}',
  '{"items":["Never store plain-text passwords","Use short-lived access tokens and long-lived refresh tokens","The /me endpoint must require a valid Bearer token"]}',
  '{"items":["Implement JWT-based authentication","Handle token expiration and refresh","Secure password storage with hashing"]}'
),
(
  'Rate Limiter Middleware',
  'rate-limiter',
  'Create an API with a configurable rate limiter. The API exposes a simple /ping endpoint. Rate limit: 100 requests per minute per IP. Return 429 Too Many Requests with a Retry-After header when exceeded.',
  'MEDIUM', 4, 1000, 50, NULL, 'LEGACY', FALSE, 18, 9, 620.75, 200,
  '{"items":[{"method":"GET","path":"/ping"},{"method":"GET","path":"/api/config"}]}',
  '{"items":["Use a sliding window or token bucket algorithm","Include X-RateLimit-Remaining and X-RateLimit-Reset headers","Store counters in memory or Redis"]}',
  '{"items":["Understand rate limiting algorithms","Implement security middleware","Use proper HTTP 429 responses"]}'
),
(
  'Paginated Product Catalog',
  'paginated-catalog',
  'Build a product catalog API that supports cursor-based pagination, filtering by category and price range, and sorting by price or name. Return pagination metadata (next cursor, total count, has_more).',
  'MEDIUM', 5, 1000, 55, 3, 'COMMUNITY', FALSE, 22, 11, 710.25, 200,
  '{"items":[{"method":"GET","path":"/api/products"},{"method":"GET","path":"/api/products/{id}"},{"method":"GET","path":"/api/categories"}]}',
  '{"items":["Cursor-based pagination scales better than offset-based","Include Link headers for HATEOAS","Allow combining multiple filters in query params"]}',
  '{"items":["Implement cursor-based pagination","Build composable query filters","Optimize response payloads for large datasets"]}'
),
(
  'Redis Cache Layer',
  'redis-cache-layer',
  'Add a Redis caching layer to an existing articles API. Cache GET responses with a 60-second TTL. Implement cache invalidation on POST/PUT/DELETE. Expose a /cache/stats endpoint showing hit/miss ratio.',
  'HARD', 6, 1000, 60, NULL, 'LEGACY', FALSE, 15, 5, 580.00, 250,
  '{"items":[{"method":"GET","path":"/api/articles"},{"method":"GET","path":"/api/articles/{id}"},{"method":"POST","path":"/api/articles"},{"method":"GET","path":"/cache/stats"}]}',
  '{"items":["Use cache-aside pattern: check cache first, fallback to DB","Invalidate related keys on writes","Track hits and misses with atomic counters"]}',
  '{"items":["Implement cache-aside pattern with Redis","Handle cache invalidation correctly","Monitor cache effectiveness"]}'
),
(
  'Real-Time Chat Room',
  'realtime-chat',
  'Build a WebSocket-based chat room API. Support joining/leaving rooms, broadcasting messages, and listing active users. Provide a REST endpoint to fetch message history (last 50 messages per room).',
  'HARD', 7, 1000, 75, 3, 'COMMUNITY', TRUE, 12, 4, 545.50, 250,
  '{"items":[{"method":"GET","path":"/api/rooms"},{"method":"GET","path":"/api/rooms/{id}/messages"},{"method":"WS","path":"/ws/chat"}]}',
  '{"items":["Use a message broker or in-memory pub/sub for broadcasting","Handle disconnect cleanup gracefully","Limit message history to avoid memory issues"]}',
  '{"items":["Implement WebSocket communication","Manage real-time state (rooms, users)","Combine REST and WebSocket in one service"]}'
),
(
  'Multi-Table Join Queries',
  'multi-table-joins',
  'Design a school database API with students, courses, and enrollments. Implement endpoints that return joined data: a student with their courses, a course with enrolled students, and enrollment statistics.',
  'MEDIUM', 8, 1000, 55, NULL, 'LEGACY', FALSE, 27, 16, 755.80, 200,
  '{"items":[{"method":"GET","path":"/api/students"},{"method":"GET","path":"/api/students/{id}/courses"},{"method":"GET","path":"/api/courses/{id}/students"},{"method":"GET","path":"/api/stats"}]}',
  '{"items":["Avoid N+1 queries by using JOINs or batch fetching","The stats endpoint should use aggregate SQL functions","Return nested objects, not flat rows"]}',
  '{"items":["Design normalized relational schemas","Write efficient JOIN queries","Return structured nested JSON responses"]}'
),
(
  'API Gateway Pattern',
  'api-gateway',
  'Implement a simple API gateway that routes requests to two downstream services (users-service and orders-service). Add request logging, timeout handling (3 s), and a /health endpoint that checks both services.',
  'HARD', 9, 1000, 70, 3, 'COMMUNITY', FALSE, 10, 3, 490.00, 250,
  '{"items":[{"method":"GET","path":"/api/users"},{"method":"GET","path":"/api/orders"},{"method":"GET","path":"/health"}]}',
  '{"items":["Use circuit breaker pattern for downstream failures","Log method, path, status, and latency for every request","The health endpoint must return degraded if one service is down"]}',
  '{"items":["Implement the API gateway pattern","Handle downstream timeouts and failures","Aggregate health checks from multiple services"]}'
),
(
  'Contract Testing with Pact',
  'contract-testing',
  'Write consumer-driven contract tests for a payments API. The API has endpoints to create a payment, get payment status, and list payments. Validate request/response schemas and status codes.',
  'HARD', 10, 1000, 60, NULL, 'LEGACY', FALSE, 8, 2, 430.00, 250,
  '{"items":[{"method":"POST","path":"/api/payments"},{"method":"GET","path":"/api/payments/{id}"},{"method":"GET","path":"/api/payments"}]}',
  '{"items":["Define the expected request and response in the consumer test","Use matchers for dynamic fields like IDs and timestamps","Run the provider verification against the generated pact file"]}',
  '{"items":["Understand consumer-driven contract testing","Write Pact consumer tests","Verify provider compliance"]}'
),
(
  'URL Shortener Service',
  'url-shortener',
  'Build a URL shortener API. POST a long URL to receive a short code. GET the short code to be redirected (301). Track click count and provide an analytics endpoint that returns total clicks and referrer breakdown.',
  'EASY', 1, 1000, 40, 3, 'COMMUNITY', TRUE, 52, 38, 830.10, 150,
  '{"items":[{"method":"POST","path":"/api/shorten"},{"method":"GET","path":"/{code}"},{"method":"GET","path":"/api/stats/{code}"}]}',
  '{"items":["Use 301 Moved Permanently for the redirect","Generate short codes with a hash or counter-based approach","Store click metadata for analytics"]}',
  '{"items":["Design a simple but complete microservice","Implement HTTP redirects correctly","Build basic analytics tracking"]}'
),
(
  'Input Validation & Sanitization',
  'input-validation',
  'Create a user registration API with strict input validation: email format, password strength (min 8 chars, uppercase, number, special char), username (alphanumeric, 3-20 chars). Sanitize all text inputs against XSS.',
  'MEDIUM', 4, 1000, 45, NULL, 'LEGACY', FALSE, 33, 20, 700.40, 200,
  '{"items":[{"method":"POST","path":"/api/users"},{"method":"GET","path":"/api/users/{id}"},{"method":"PUT","path":"/api/users/{id}"}]}',
  '{"items":["Use regex for format validation but also check for common XSS patterns","Return detailed error messages with field-level granularity","Strip HTML tags from free-text fields before storage"]}',
  '{"items":["Implement thorough input validation","Prevent XSS through sanitization","Return developer-friendly validation errors"]}'
)
ON CONFLICT (slug) DO NOTHING;

-- ===========================================
-- Seed: EXTREME challenges (the hardest tier; difficulty = EXTREME)
-- Endpoint lists carry explicit expectStatus so the black-box HTTP suite
-- is deterministic. Reference solutions live in /examples (perfect + imperfect).
-- ===========================================
INSERT INTO challenges (title, slug, description, difficulty, category_id, max_score, time_limit_minutes, created_by, origin, featured, times_attempted, times_completed, average_score, xp_reward, required_endpoints, hints, learning_objectives) VALUES
(
  'Idempotent Payment Processing API',
  'idempotent-payments',
  'Build a payment API that is safe to retry. Every POST /api/payments accepts an Idempotency-Key: replaying the same key must return the original payment, never a duplicate charge. Payments can be captured exactly once and expose an append-only event trail. Concurrency and double-submit must never create two charges for one key.',
  'EXTREME', 4, 1000, 90, NULL, 'LEGACY', TRUE, 0, 0, 0.00, 400,
  '{"items":[{"method":"GET","path":"/api/payments","expectStatus":200},{"method":"POST","path":"/api/payments","expectStatus":201},{"method":"GET","path":"/api/payments/{id}","expectStatus":200},{"method":"GET","path":"/api/payments/999","expectStatus":404},{"method":"POST","path":"/api/payments/{id}/capture","expectStatus":200},{"method":"GET","path":"/api/payments/{id}/events","expectStatus":200}]}',
  '{"items":["Store payments keyed by the Idempotency-Key; a repeated key returns the stored result with the same id","Capture must be idempotent: a second capture returns the same captured state, not an error","Model state changes as appended events (CREATED, CAPTURED) rather than mutating a single row in place"]}',
  '{"items":["Design idempotent write endpoints safe under retries","Guarantee exactly-once side effects with idempotency keys","Expose an append-only event history for auditability"]}'
),
(
  'Event-Sourced Banking Ledger',
  'event-sourced-ledger',
  'Implement an account ledger where the balance is never stored directly: it is a projection of an append-only transaction log. POST transactions (DEPOSIT/WITHDRAW) append events; GET /api/accounts/{id} returns the balance folded from those events. Overdrafts must be rejected and the log must stay immutable and ordered.',
  'EXTREME', 8, 1000, 90, NULL, 'LEGACY', FALSE, 0, 0, 0.00, 400,
  '{"items":[{"method":"GET","path":"/api/accounts","expectStatus":200},{"method":"POST","path":"/api/accounts","expectStatus":201},{"method":"GET","path":"/api/accounts/{id}","expectStatus":200},{"method":"GET","path":"/api/accounts/{id}/transactions","expectStatus":200},{"method":"POST","path":"/api/accounts/{id}/transactions","expectStatus":201},{"method":"GET","path":"/api/accounts/999","expectStatus":404}]}',
  '{"items":["Never store the balance; derive it by folding the transaction events on read","Append events in order and never mutate or delete past entries","Reject a WITHDRAW that would drive the balance negative before appending it"]}',
  '{"items":["Apply event sourcing to derive state from an append-only log","Build read-side projections from events","Enforce invariants (no overdraft) at append time"]}'
),
(
  'Multi-Tenant RBAC SaaS API',
  'multi-tenant-rbac',
  'Design a multi-tenant API where every resource belongs to a tenant and is invisible across tenant boundaries. Members have roles (OWNER, ADMIN, MEMBER) that gate what they can do. Listing a tenant''s members must only ever return that tenant''s members, and cross-tenant access must be impossible even with a valid id.',
  'EXTREME', 3, 1000, 90, NULL, 'LEGACY', FALSE, 0, 0, 0.00, 400,
  '{"items":[{"method":"GET","path":"/api/tenants","expectStatus":200},{"method":"POST","path":"/api/tenants","expectStatus":201},{"method":"GET","path":"/api/tenants/{id}","expectStatus":200},{"method":"GET","path":"/api/tenants/{id}/members","expectStatus":200},{"method":"POST","path":"/api/tenants/{id}/members","expectStatus":201},{"method":"GET","path":"/api/tenants/999","expectStatus":404}]}',
  '{"items":["Scope every query by tenant id so data never leaks across tenants","Enforce role checks (OWNER/ADMIN can add members) before mutating","Return 404 (not 403) for resources outside the caller''s tenant to avoid leaking existence"]}',
  '{"items":["Implement strict tenant isolation","Model role-based access control (RBAC)","Avoid cross-tenant data leakage by design"]}'
),
(
  'Distributed Saga Order Orchestration',
  'distributed-saga-orchestration',
  'Orchestrate an order across payment, inventory and shipping steps as a saga. Creating an order runs the steps in sequence; if a later step fails, earlier steps must be compensated (rolled back) so the system ends consistent. Cancelling an in-flight order triggers compensation. A /health endpoint reports orchestrator readiness.',
  'EXTREME', 9, 1000, 90, NULL, 'LEGACY', FALSE, 0, 0, 0.00, 400,
  '{"items":[{"method":"GET","path":"/api/orders","expectStatus":200},{"method":"POST","path":"/api/orders","expectStatus":201},{"method":"GET","path":"/api/orders/{id}","expectStatus":200},{"method":"POST","path":"/api/orders/{id}/cancel","expectStatus":200},{"method":"GET","path":"/health","expectStatus":200},{"method":"GET","path":"/api/orders/999","expectStatus":404}]}',
  '{"items":["Model the saga as ordered steps each with a matching compensation action","On failure, run compensations in reverse order of the steps already completed","Expose the saga state (PENDING/COMPLETED/COMPENSATED) on the order resource"]}',
  '{"items":["Implement the saga pattern with compensating transactions","Keep distributed workflows eventually consistent","Track and expose orchestration state"]}'
),
(
  'High-Throughput Time-Series Ingestion',
  'timeseries-ingestion',
  'Build an ingestion API for time-series points optimized for throughput. Clients batch-write points to a series; reads return recent points and a downsampled aggregate (min/max/avg per bucket). The hot read path must stay fast and allocate little under sustained load.',
  'EXTREME', 5, 1000, 90, NULL, 'LEGACY', FALSE, 0, 0, 0.00, 400,
  '{"items":[{"method":"GET","path":"/api/series","expectStatus":200},{"method":"POST","path":"/api/series","expectStatus":201},{"method":"GET","path":"/api/series/{id}","expectStatus":200},{"method":"GET","path":"/api/series/{id}/points","expectStatus":200},{"method":"POST","path":"/api/series/{id}/points","expectStatus":201},{"method":"GET","path":"/api/series/{id}/aggregate","expectStatus":200}]}',
  '{"items":["Accept points in batches to amortize per-request overhead","Keep the read path allocation-light: precompute or cache aggregates per bucket","Use ring buffers or bounded windows so memory stays flat under sustained ingest"]}',
  '{"items":["Design high-throughput ingestion endpoints","Implement downsampling/aggregation over time buckets","Optimize the hot path for latency and memory"]}'
)
ON CONFLICT (slug) DO NOTHING;

-- ===========================================
-- Seed: submissions
-- user 1 = arclight (8 completed), user 2 = byterunner (4 completed)
-- Some COMPLETED, some FAILED for variety
-- ===========================================
INSERT INTO submissions (challenge_id, user_id, status, total_score, correctness_score, performance_score, design_score, build_logs, test_logs, created_at, completed_at) VALUES
-- arclight submissions
(1,  1, 'COMPLETED', 872.50, 450.00, 220.00, 202.50,
  E'[BUILD] Compiling project...\n[BUILD] Resolving dependencies...\n[BUILD] Build successful in 4.2s',
  E'[TEST] GET /api/books => 200 OK (12ms)\n[TEST] POST /api/books => 201 Created (18ms)\n[TEST] GET /api/books/1 => 200 OK (8ms)\n[TEST] PUT /api/books/1 => 200 OK (15ms)\n[TEST] DELETE /api/books/1 => 204 No Content (10ms)\n[TEST] GET /api/books/999 => 404 Not Found (6ms)\n[TEST] 14/15 tests passed\n[TEST] Score: 872.5/1000',
  NOW() - interval '12 days', NOW() - interval '12 days' + interval '22 minutes'),

(2,  1, 'COMPLETED', 950.00, 500.00, 240.00, 210.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 3.1s',
  E'[TEST] GET /api/todos => 200 OK (9ms)\n[TEST] POST /api/todos => 201 Created (14ms)\n[TEST] PATCH /api/todos/1/complete => 200 OK (11ms)\n[TEST] DELETE /api/todos/1 => 204 No Content (8ms)\n[TEST] 18/18 tests passed\n[TEST] Score: 950.0/1000',
  NOW() - interval '11 days', NOW() - interval '11 days' + interval '18 minutes'),

(3,  1, 'COMPLETED', 720.00, 380.00, 180.00, 160.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 5.8s',
  E'[TEST] POST /api/auth/register => 201 Created (45ms)\n[TEST] POST /api/auth/login => 200 OK (32ms)\n[TEST] GET /api/auth/me => 200 OK (8ms)\n[TEST] POST /api/auth/refresh => 200 OK (12ms)\n[TEST] GET /api/auth/me (expired) => 401 Unauthorized (5ms)\n[TEST] 11/14 tests passed\n[TEST] Score: 720.0/1000',
  NOW() - interval '10 days', NOW() - interval '10 days' + interval '38 minutes'),

(5,  1, 'COMPLETED', 810.00, 420.00, 210.00, 180.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 4.0s',
  E'[TEST] GET /api/products?cursor=&limit=10 => 200 OK (22ms)\n[TEST] GET /api/products?category=electronics => 200 OK (18ms)\n[TEST] GET /api/products?sort=price_asc => 200 OK (20ms)\n[TEST] 12/14 tests passed\n[TEST] Score: 810.0/1000',
  NOW() - interval '8 days', NOW() - interval '8 days' + interval '30 minutes'),

(7,  1, 'FAILED', NULL, NULL, NULL, NULL,
  E'[BUILD] Compiling project...\n[BUILD] ERROR: WebSocket dependency not found\n[BUILD] Build failed',
  NULL,
  NOW() - interval '7 days', NULL),

(7,  1, 'COMPLETED', 640.00, 320.00, 170.00, 150.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 6.2s',
  E'[TEST] WS /ws/chat connect => OK (120ms)\n[TEST] WS send message => broadcast received (45ms)\n[TEST] GET /api/rooms => 200 OK (14ms)\n[TEST] GET /api/rooms/1/messages => 200 OK (19ms)\n[TEST] 9/14 tests passed\n[TEST] Score: 640.0/1000',
  NOW() - interval '6 days', NOW() - interval '6 days' + interval '52 minutes'),

(8,  1, 'COMPLETED', 790.00, 410.00, 200.00, 180.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 3.5s',
  E'[TEST] GET /api/students => 200 OK (15ms)\n[TEST] GET /api/students/1/courses => 200 OK (28ms)\n[TEST] GET /api/courses/1/students => 200 OK (25ms)\n[TEST] GET /api/stats => 200 OK (35ms)\n[TEST] 13/15 tests passed\n[TEST] Score: 790.0/1000',
  NOW() - interval '4 days', NOW() - interval '4 days' + interval '26 minutes'),

(11, 1, 'COMPLETED', 910.00, 470.00, 230.00, 210.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 2.8s',
  E'[TEST] POST /api/shorten => 201 Created (12ms)\n[TEST] GET /abc123 => 301 Moved (6ms)\n[TEST] GET /api/stats/abc123 => 200 OK (9ms)\n[TEST] 16/17 tests passed\n[TEST] Score: 910.0/1000',
  NOW() - interval '2 days', NOW() - interval '2 days' + interval '15 minutes'),

(12, 1, 'COMPLETED', 780.00, 400.00, 190.00, 190.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 3.3s',
  E'[TEST] POST /api/users (valid) => 201 Created (14ms)\n[TEST] POST /api/users (bad email) => 400 Bad Request (8ms)\n[TEST] POST /api/users (weak password) => 400 Bad Request (7ms)\n[TEST] POST /api/users (XSS attempt) => 201 Created, sanitized (16ms)\n[TEST] 13/15 tests passed\n[TEST] Score: 780.0/1000',
  NOW() - interval '1 day', NOW() - interval '1 day' + interval '20 minutes'),

-- byterunner submissions
(1,  2, 'COMPLETED', 690.00, 350.00, 180.00, 160.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 5.1s',
  E'[TEST] GET /api/books => 200 OK (18ms)\n[TEST] POST /api/books => 201 Created (22ms)\n[TEST] DELETE /api/books/1 => 204 No Content (12ms)\n[TEST] 10/15 tests passed\n[TEST] Score: 690.0/1000',
  NOW() - interval '9 days', NOW() - interval '9 days' + interval '35 minutes'),

(2,  2, 'COMPLETED', 880.00, 460.00, 220.00, 200.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 3.4s',
  E'[TEST] GET /api/todos => 200 OK (10ms)\n[TEST] POST /api/todos => 201 Created (15ms)\n[TEST] PATCH /api/todos/1/complete => 200 OK (12ms)\n[TEST] 17/18 tests passed\n[TEST] Score: 880.0/1000',
  NOW() - interval '7 days', NOW() - interval '7 days' + interval '25 minutes'),

(3,  2, 'FAILED', NULL, NULL, NULL, NULL,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 4.5s',
  E'[TEST] POST /api/auth/register => 201 Created (40ms)\n[TEST] POST /api/auth/login => 200 OK (28ms)\n[TEST] GET /api/auth/me => 500 Internal Server Error (5ms)\n[TEST] FATAL: 4/14 tests passed — threshold not met\n[TEST] Status: FAILED',
  NOW() - interval '6 days', NULL),

(11, 2, 'COMPLETED', 845.00, 440.00, 215.00, 190.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 2.9s',
  E'[TEST] POST /api/shorten => 201 Created (11ms)\n[TEST] GET /xyz789 => 301 Moved (5ms)\n[TEST] GET /api/stats/xyz789 => 200 OK (10ms)\n[TEST] POST /api/shorten (duplicate) => 200 OK (8ms)\n[TEST] 15/17 tests passed\n[TEST] Score: 845.0/1000',
  NOW() - interval '3 days', NOW() - interval '3 days' + interval '19 minutes'),

(12, 2, 'COMPLETED', 720.00, 370.00, 180.00, 170.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 3.6s',
  E'[TEST] POST /api/users (valid) => 201 Created (16ms)\n[TEST] POST /api/users (bad email) => 400 Bad Request (9ms)\n[TEST] PUT /api/users/1 (XSS) => 200 OK, sanitized (14ms)\n[TEST] 12/15 tests passed\n[TEST] Score: 720.0/1000',
  NOW() - interval '1 day', NOW() - interval '1 day' + interval '28 minutes'),

-- nullpointer submissions (user 5, 1 challenge completed = unranked)
(2, 5, 'COMPLETED', 610.00, 310.00, 160.00, 140.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 5.8s',
  E'[TEST] GET /api/todos => 200 OK (25ms)\n[TEST] POST /api/todos => 201 Created (30ms)\n[TEST] PUT /api/todos/1 => 200 OK (22ms)\n[TEST] 9/18 tests passed\n[TEST] Score: 610.0/1000',
  NOW() - interval '3 days', NOW() - interval '3 days' + interval '32 minutes'),

-- devmaria submissions (user 6, 6 challenges completed = ranked)
(1,  6, 'COMPLETED', 920.00, 475.00, 235.00, 210.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 3.0s',
  E'[TEST] GET /api/books => 200 OK (10ms)\n[TEST] POST /api/books => 201 Created (14ms)\n[TEST] DELETE /api/books/1 => 204 No Content (8ms)\n[TEST] 15/15 tests passed\n[TEST] Score: 920.0/1000',
  NOW() - interval '10 days', NOW() - interval '10 days' + interval '20 minutes'),

(2,  6, 'COMPLETED', 890.00, 460.00, 225.00, 205.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 3.2s',
  E'[TEST] GET /api/todos => 200 OK (11ms)\n[TEST] POST /api/todos => 201 Created (16ms)\n[TEST] PATCH /api/todos/1/complete => 200 OK (10ms)\n[TEST] 17/18 tests passed\n[TEST] Score: 890.0/1000',
  NOW() - interval '9 days', NOW() - interval '9 days' + interval '22 minutes'),

(3,  6, 'COMPLETED', 780.00, 400.00, 195.00, 185.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 4.5s',
  E'[TEST] POST /api/auth/register => 201 Created (38ms)\n[TEST] POST /api/auth/login => 200 OK (25ms)\n[TEST] GET /api/auth/me => 200 OK (10ms)\n[TEST] 12/14 tests passed\n[TEST] Score: 780.0/1000',
  NOW() - interval '7 days', NOW() - interval '7 days' + interval '35 minutes'),

(4,  6, 'COMPLETED', 830.00, 430.00, 210.00, 190.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 3.8s',
  E'[TEST] GET /ping => 200 OK (3ms)\n[TEST] GET /ping (rate limited) => 429 Too Many Requests (2ms)\n[TEST] 13/14 tests passed\n[TEST] Score: 830.0/1000',
  NOW() - interval '5 days', NOW() - interval '5 days' + interval '28 minutes'),

(8,  6, 'COMPLETED', 860.00, 445.00, 220.00, 195.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 3.3s',
  E'[TEST] GET /api/students => 200 OK (14ms)\n[TEST] GET /api/students/1/courses => 200 OK (22ms)\n[TEST] GET /api/stats => 200 OK (30ms)\n[TEST] 14/15 tests passed\n[TEST] Score: 860.0/1000',
  NOW() - interval '3 days', NOW() - interval '3 days' + interval '24 minutes'),

(11, 6, 'COMPLETED', 940.00, 480.00, 245.00, 215.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 2.5s',
  E'[TEST] POST /api/shorten => 201 Created (9ms)\n[TEST] GET /abc456 => 301 Moved (4ms)\n[TEST] GET /api/stats/abc456 => 200 OK (8ms)\n[TEST] 17/17 tests passed\n[TEST] Score: 940.0/1000',
  NOW() - interval '1 day', NOW() - interval '1 day' + interval '14 minutes'),

-- kodekat submissions (user 8, 2 challenges completed = unranked)
(1,  8, 'COMPLETED', 780.00, 400.00, 200.00, 180.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 4.2s',
  E'[TEST] GET /api/books => 200 OK (15ms)\n[TEST] POST /api/books => 201 Created (20ms)\n[TEST] DELETE /api/books/1 => 204 No Content (11ms)\n[TEST] 12/15 tests passed\n[TEST] Score: 780.0/1000',
  NOW() - interval '5 days', NOW() - interval '5 days' + interval '25 minutes'),

(11, 8, 'COMPLETED', 870.00, 450.00, 220.00, 200.00,
  E'[BUILD] Compiling project...\n[BUILD] Build successful in 2.7s',
  E'[TEST] POST /api/shorten => 201 Created (10ms)\n[TEST] GET /qrs321 => 301 Moved (5ms)\n[TEST] GET /api/stats/qrs321 => 200 OK (9ms)\n[TEST] 16/17 tests passed\n[TEST] Score: 870.0/1000',
  NOW() - interval '2 days', NOW() - interval '2 days' + interval '18 minutes')
ON CONFLICT DO NOTHING;

-- ===========================================
-- Seed: leaderboard_entries (best scores per user+challenge)
-- arclight=1, byterunner=2, nullpointer=5, devmaria=6, kodekat=8
-- ===========================================
INSERT INTO leaderboard_entries (challenge_id, user_id, submission_id, username, score, completion_time_seconds, rank) VALUES
  (1,  1, 1,  'arclight',    873, 1320, 1),
  (2,  1, 2,  'arclight',    950, 1080, 1),
  (3,  1, 3,  'arclight',    720, 2280, 2),
  (5,  1, 4,  'arclight',    810, 1800, 1),
  (7,  1, 6,  'arclight',    640, 3120, 1),
  (8,  1, 7,  'arclight',    790, 1560, 2),
  (11, 1, 8,  'arclight',    910,  900, 2),
  (12, 1, 9,  'arclight',    780, 1200, 1),
  (1,  2, 10, 'byterunner',  690, 2100, 3),
  (2,  2, 11, 'byterunner',  880, 1500, 2),
  (11, 2, 13, 'byterunner',  845, 1140, 3),
  (12, 2, 14, 'byterunner',  720, 1680, 2),
  (2,  5, 15, 'nullpointer', 610, 1920, 4),
  (1,  6, 16, 'devmaria',    920, 1200, 1),
  (2,  6, 17, 'devmaria',    890, 1320, 1),
  (3,  6, 18, 'devmaria',    780, 2100, 1),
  (4,  6, 19, 'devmaria',    830, 1680, 1),
  (8,  6, 20, 'devmaria',    860, 1440, 1),
  (11, 6, 21, 'devmaria',    940,  840, 1),
  (1,  8, 22, 'kodekat',     780, 1500, 2),
  (11, 8, 23, 'kodekat',     870, 1080, 2)
ON CONFLICT (challenge_id, user_id) DO NOTHING;

-- ===========================================
-- Seed: teacher_groups  (profoak = id 3, profsanchez = id 7)
-- ===========================================
INSERT INTO teacher_groups (name, description, teacher_id) VALUES
  ('DAW 2ºA',             'Desarrollo de Aplicaciones Web — segundo curso, grupo A',    3),
  ('ASIR 1ºB',            'Administración de Sistemas — primer curso, grupo B',         3),
  ('Bootcamp APIs',       'Taller intensivo de diseño de APIs REST',                    3),
  ('Backend Avanzado',    'Microservicios, Docker y despliegue cloud',                  7),
  ('Intro Programación',  'Fundamentos de programación y lógica computacional',         7)
ON CONFLICT DO NOTHING;

-- Shared group example: profoak (3) + profsanchez (7) co-teach DAW 2ºA (id 1)
UPDATE teacher_groups SET co_teacher_id = 7 WHERE id = 1 AND teacher_id = 3;

-- ===========================================
-- Seed: teacher_group_members
-- arclight=1, byterunner=2, nullpointer=5, devmaria=6, kodekat=8
-- ===========================================
INSERT INTO teacher_group_members (group_id, user_id) VALUES
  (1, 1),
  (1, 2),
  (1, 6),
  (2, 2),
  (2, 5),
  (4, 1),
  (4, 6),
  (4, 8),
  (5, 5),
  (5, 8)
ON CONFLICT DO NOTHING;

-- ===========================================
-- Table: test_results
-- ===========================================
CREATE TABLE IF NOT EXISTS test_results (
    id BIGSERIAL PRIMARY KEY,
    submission_id BIGINT REFERENCES submissions(id) ON DELETE CASCADE,
    test_name VARCHAR(200) NOT NULL,
    test_type VARCHAR(50),
    status VARCHAR(20),
    expected_result TEXT,
    actual_result TEXT,
    error_message TEXT,
    execution_time_ms DECIMAL(10,2),
    request_method VARCHAR(10),
    request_path VARCHAR(500),
    request_headers JSONB,
    request_body TEXT,
    response_status INT,
    response_headers JSONB,
    response_body TEXT,
    score_awarded INT DEFAULT 0,
    max_score INT,
    created_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_test_results_submission ON test_results(submission_id);
CREATE INDEX IF NOT EXISTS idx_test_results_status ON test_results(status);

-- ===========================================
-- Seed: test_results (for completed submissions)
-- ===========================================
INSERT INTO test_results (submission_id, test_name, test_type, status, expected_result, actual_result, execution_time_ms, request_method, request_path, response_status, score_awarded, max_score) VALUES
  -- Submission 1 (arclight, challenge 1)
  (1, 'Functional: GET /api/items',     'FUNCTIONAL',  'PASSED', 'HTTP 200', 'HTTP 200', 45.20,  'GET',    '/api/items',     200, 100, 100),
  (1, 'Functional: POST /api/items',    'FUNCTIONAL',  'PASSED', 'HTTP 201', 'HTTP 201', 32.80,  'POST',   '/api/items',     201, 100, 100),
  (1, 'Functional: GET /api/items/1',   'FUNCTIONAL',  'PASSED', 'HTTP 200', 'HTTP 200', 18.50,  'GET',    '/api/items/1',   200, 100, 100),
  (1, 'Functional: PUT /api/items/1',   'FUNCTIONAL',  'PASSED', 'HTTP 200', 'HTTP 200', 28.30,  'PUT',    '/api/items/1',   200, 100, 100),
  (1, 'Functional: DELETE /api/items/1','FUNCTIONAL',  'PASSED', 'HTTP 204', 'HTTP 204', 15.10,  'DELETE', '/api/items/1',   204, 100, 100),
  (1, 'Functional: GET /api/items/999', 'FUNCTIONAL',  'FAILED', 'HTTP 404', 'HTTP 500', 12.90,  'GET',    '/api/items/999', 500,   0, 100),
  (1, 'Performance: Throughput (RPS)',  'PERFORMANCE', 'PASSED', '>= 100 RPS',  '245 RPS',  15000.00, 'GET', '/api/items', NULL, 50, 50),
  (1, 'Performance: Avg Response Time', 'PERFORMANCE', 'PASSED', '<= 100ms',    '42ms',     42.00,    'GET', '/api/items', NULL, 50, 50),
  (1, 'Design: Proper HTTP status codes','DESIGN',     'PASSED', 'Compliant', 'Compliant',  2.10, NULL, NULL, NULL, 40, 40),
  (1, 'Design: RESTful URL naming',     'DESIGN',     'PASSED', 'Compliant', 'Compliant',  1.50, NULL, NULL, NULL, 40, 40),
  (1, 'Design: Content-Type headers',   'DESIGN',     'FAILED', 'Compliant', 'Non-compliant', 1.80, NULL, NULL, NULL, 0, 40),

  -- Submission 2 (arclight, challenge 2)
  (2, 'Functional: GET /api/users',     'FUNCTIONAL',  'PASSED', 'HTTP 200', 'HTTP 200', 38.40,  'GET',  '/api/users',     200, 100, 100),
  (2, 'Functional: POST /api/users',    'FUNCTIONAL',  'PASSED', 'HTTP 201', 'HTTP 201', 52.10,  'POST', '/api/users',     201, 100, 100),
  (2, 'Functional: GET /api/users/1',   'FUNCTIONAL',  'PASSED', 'HTTP 200', 'HTTP 200', 22.70,  'GET',  '/api/users/1',   200, 100, 100),
  (2, 'Performance: Throughput (RPS)',  'PERFORMANCE', 'PASSED', '>= 100 RPS',  '310 RPS',  15000.00, 'GET', '/api/users', NULL, 50, 50),
  (2, 'Performance: Avg Response Time', 'PERFORMANCE', 'PASSED', '<= 100ms',    '28ms',     28.00,    'GET', '/api/users', NULL, 50, 50),
  (2, 'Design: Proper HTTP status codes','DESIGN',     'PASSED', 'Compliant', 'Compliant',  1.90, NULL, NULL, NULL, 40, 40),
  (2, 'Design: Error response format',  'DESIGN',     'PASSED', 'Compliant', 'Compliant',  2.30, NULL, NULL, NULL, 40, 40),

  -- Submission 10 (byterunner, challenge 1)
  (10, 'Functional: GET /api/items',    'FUNCTIONAL',  'PASSED', 'HTTP 200', 'HTTP 200', 62.30,  'GET',    '/api/items',     200, 100, 100),
  (10, 'Functional: POST /api/items',   'FUNCTIONAL',  'PASSED', 'HTTP 201', 'HTTP 201', 48.90,  'POST',   '/api/items',     201, 100, 100),
  (10, 'Functional: DELETE /api/items/1','FUNCTIONAL', 'FAILED', 'HTTP 204', 'HTTP 405', 21.40,  'DELETE', '/api/items/1',   405,   0, 100),
  (10, 'Performance: Throughput (RPS)', 'PERFORMANCE', 'FAILED', '>= 100 RPS',  '78 RPS',   15000.00, 'GET', '/api/items', NULL, 15, 50),
  (10, 'Performance: Avg Response Time','PERFORMANCE', 'PASSED', '<= 100ms',    '85ms',     85.00,    'GET', '/api/items', NULL, 50, 50),
  (10, 'Design: Proper HTTP status codes','DESIGN',    'FAILED', 'Compliant', 'Non-compliant', 1.70, NULL, NULL, NULL, 0, 40),
  (10, 'Design: RESTful URL naming',    'DESIGN',     'PASSED', 'Compliant', 'Compliant',  1.40, NULL, NULL, NULL, 40, 40)
ON CONFLICT DO NOTHING;

-- ===========================================
-- Table: notifications (in-app; notification-service)
-- ===========================================
CREATE TABLE IF NOT EXISTS notifications (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    type VARCHAR(64) NOT NULL,
    importance VARCHAR(32) NOT NULL DEFAULT 'INFO',
    title VARCHAR(255) NOT NULL,
    body TEXT,
    metadata_json TEXT,
    source_submission_id BIGINT,
    read_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_notifications_user_submission UNIQUE (user_id, source_submission_id)
);

CREATE INDEX IF NOT EXISTS idx_notifications_user_created ON notifications(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_notifications_user_unread ON notifications(user_id, created_at DESC) WHERE read_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_notifications_user_importance ON notifications(user_id, importance, created_at DESC);

-- ===========================================
-- Table: docs_feedback (student docs usefulness votes)
-- ===========================================
CREATE TABLE IF NOT EXISTS docs_feedback (
    id BIGSERIAL PRIMARY KEY,
    section_key VARCHAR(80) NOT NULL,
    helpful BOOLEAN NOT NULL,
    source_path VARCHAR(200) NOT NULL DEFAULT '/docs',
    user_id BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_docs_feedback_section ON docs_feedback(section_key);
CREATE INDEX IF NOT EXISTS idx_docs_feedback_created_at ON docs_feedback(created_at);

-- ===========================================
-- Table: product_events (analytics-ready BI events)
-- ===========================================
CREATE TABLE IF NOT EXISTS product_events (
    id BIGSERIAL PRIMARY KEY,
    event_name VARCHAR(120) NOT NULL,
    event_type VARCHAR(64) NOT NULL DEFAULT 'PRODUCT',
    source VARCHAR(80) NOT NULL DEFAULT 'frontend',
    user_id BIGINT,
    session_id VARCHAR(120),
    properties_json TEXT,
    occurred_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_product_events_time ON product_events(occurred_at);
CREATE INDEX IF NOT EXISTS idx_product_events_name ON product_events(event_name);
CREATE INDEX IF NOT EXISTS idx_product_events_source ON product_events(source);
CREATE INDEX IF NOT EXISTS idx_product_events_user_time ON product_events(user_id, occurred_at DESC) WHERE user_id IS NOT NULL;

-- ===========================================
-- Achievements (auth-service; seeded at runtime if empty)
-- ===========================================
CREATE TABLE IF NOT EXISTS achievement_definitions (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    title VARCHAR(160) NOT NULL,
    description TEXT,
    icon_key VARCHAR(32),
    tier VARCHAR(20) NOT NULL DEFAULT 'COMMON',
    sort_order INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT uq_achievement_definitions_code UNIQUE (code)
);

CREATE TABLE IF NOT EXISTS user_achievements (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    achievement_id BIGINT NOT NULL REFERENCES achievement_definitions(id) ON DELETE CASCADE,
    unlocked_at TIMESTAMP NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_user_achievements_user_achievement UNIQUE (user_id, achievement_id)
);

CREATE INDEX IF NOT EXISTS idx_user_achievements_user ON user_achievements(user_id);

-- Profile badges (collectible chips; rank badges are computed dynamically)
CREATE TABLE IF NOT EXISTS profile_badge_definitions (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    display_label VARCHAR(48) NOT NULL,
    title VARCHAR(160) NOT NULL,
    description TEXT,
    style_key VARCHAR(32) NOT NULL,
    tier VARCHAR(20) NOT NULL DEFAULT 'COMMON',
    sort_order INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT uq_profile_badge_definitions_code UNIQUE (code)
);

CREATE TABLE IF NOT EXISTS user_profile_badges (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    badge_id BIGINT NOT NULL REFERENCES profile_badge_definitions(id) ON DELETE CASCADE,
    unlocked_at TIMESTAMP NOT NULL DEFAULT NOW(),
    displayed BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_user_profile_badges_user_badge UNIQUE (user_id, badge_id)
);

CREATE INDEX IF NOT EXISTS idx_user_profile_badges_user ON user_profile_badges(user_id);

-- Weekly streak (auth-service)
CREATE TABLE IF NOT EXISTS user_streak_state (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    current_streak_weeks INT NOT NULL DEFAULT 0,
    longest_streak_weeks INT NOT NULL DEFAULT 0,
    last_qualified_iso_year INT,
    last_qualified_iso_week INT,
    last_processed_iso_year INT,
    last_processed_iso_week INT
);

CREATE TABLE IF NOT EXISTS user_weekly_progress (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    iso_year INT NOT NULL,
    iso_week INT NOT NULL,
    xp_earned INT NOT NULL DEFAULT 0,
    qualifying_distinct_count INT NOT NULL DEFAULT 0,
    qualified BOOLEAN NOT NULL DEFAULT FALSE,
    qualified_via VARCHAR(8),
    CONSTRAINT uq_user_weekly_progress_user_week UNIQUE (user_id, iso_year, iso_week)
);

CREATE TABLE IF NOT EXISTS user_weekly_streak_challenges (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    iso_year INT NOT NULL,
    iso_week INT NOT NULL,
    challenge_id BIGINT NOT NULL,
    CONSTRAINT uq_user_weekly_streak_challenge UNIQUE (user_id, iso_year, iso_week, challenge_id)
);

CREATE INDEX IF NOT EXISTS idx_user_weekly_progress_user ON user_weekly_progress(user_id);
CREATE INDEX IF NOT EXISTS idx_user_weekly_streak_challenges_user ON user_weekly_streak_challenges(user_id);

-- ===========================================
-- Admin capabilities (one row per admin × capability).
-- Same contract as docker/postgres/create-admin-permissions.sql.
-- Seed admins receive MODERATION + BI, then CONTENT when both are held,
-- so the seed supreme stays supreme.
-- ===========================================
CREATE TABLE IF NOT EXISTS admin_permissions (
    id            BIGSERIAL PRIMARY KEY,
    admin_user_id BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    capability    VARCHAR(20) NOT NULL,
    granted_at    TIMESTAMP   NOT NULL DEFAULT NOW(),
    granted_by    VARCHAR(100),
    UNIQUE (admin_user_id, capability)
);
CREATE INDEX IF NOT EXISTS idx_admin_permissions_user ON admin_permissions(admin_user_id);

INSERT INTO admin_permissions (admin_user_id, capability, granted_by)
SELECT u.id, c.capability, 'migration'
FROM users u
CROSS JOIN (VALUES ('MODERATION'), ('BI')) AS c(capability)
WHERE u.role = 'ADMIN'
ON CONFLICT (admin_user_id, capability) DO NOTHING;

-- content-backfill: admins holding both MODERATION and BI
INSERT INTO admin_permissions (admin_user_id, capability, granted_by)
SELECT moderation.admin_user_id, 'CONTENT', 'migration'
FROM admin_permissions moderation
JOIN admin_permissions bi
  ON bi.admin_user_id = moderation.admin_user_id
 AND bi.capability = 'BI'
WHERE moderation.capability = 'MODERATION'
ON CONFLICT (admin_user_id, capability) DO NOTHING;

-- ===========================================
-- Social beta (social-service). Mirrored from create-social-beta.sql.
-- Relational columns only. Reports are a table. Reaction targets are polymorphic
-- (activity or post), so they are not a single FK; the service deletes them.
-- ===========================================
CREATE TABLE IF NOT EXISTS social_activity_entries (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    activity_type VARCHAR(40) NOT NULL,
    source_event_id VARCHAR(180) NOT NULL,
    challenge_id BIGINT,
    challenge_title VARCHAR(200),
    score INTEGER,
    previous_value INTEGER,
    new_value INTEGER,
    delta INTEGER,
    label_before VARCHAR(40),
    label_after VARCHAR(40),
    achievement_code VARCHAR(80),
    achievement_title VARCHAR(200),
    streak_weeks INTEGER,
    hidden BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_social_activity_source UNIQUE (source_event_id)
);

CREATE INDEX IF NOT EXISTS idx_social_activity_user_created
    ON social_activity_entries (user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS social_posts (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    submission_id BIGINT NOT NULL,
    challenge_id BIGINT,
    challenge_title VARCHAR(200),
    caption VARCHAR(500),
    total_score INTEGER NOT NULL,
    technical_score INTEGER NOT NULL DEFAULT 0,
    ai_score INTEGER NOT NULL DEFAULT 0,
    tests_passed INTEGER NOT NULL DEFAULT 0,
    tests_failed INTEGER NOT NULL DEFAULT 0,
    avg_response_ms INTEGER,
    p95_response_ms INTEGER,
    p99_response_ms INTEGER,
    rps INTEGER,
    hidden BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_social_posts_submission UNIQUE (submission_id)
);

CREATE INDEX IF NOT EXISTS idx_social_posts_user_created
    ON social_posts (user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS social_post_test_results (
    id BIGSERIAL PRIMARY KEY,
    post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE,
    test_name VARCHAR(200) NOT NULL,
    passed BOOLEAN NOT NULL,
    CONSTRAINT uq_social_post_test UNIQUE (post_id, test_name)
);

CREATE TABLE IF NOT EXISTS social_post_scores (
    id BIGSERIAL PRIMARY KEY,
    post_id BIGINT NOT NULL REFERENCES social_posts(id) ON DELETE CASCADE,
    score_key VARCHAR(40) NOT NULL,
    score_value INTEGER NOT NULL,
    max_value INTEGER,
    CONSTRAINT uq_social_post_score UNIQUE (post_id, score_key)
);

CREATE TABLE IF NOT EXISTS social_reactions (
    id BIGSERIAL PRIMARY KEY,
    target_type VARCHAR(20) NOT NULL,
    target_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    reaction VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_social_reaction_user UNIQUE (target_type, target_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_social_reactions_target
    ON social_reactions (target_type, target_id);

CREATE TABLE IF NOT EXISTS social_privacy_settings (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    activity_visibility VARCHAR(20) NOT NULL DEFAULT 'FRIENDS',
    friend_post_notifications BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS social_reports (
    id BIGSERIAL PRIMARY KEY,
    target_type VARCHAR(20) NOT NULL,
    target_id BIGINT NOT NULL,
    reporter_user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    reason VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_social_report_once UNIQUE (target_type, target_id, reporter_user_id)
);

CREATE INDEX IF NOT EXISTS idx_social_reports_created
    ON social_reports (created_at DESC);

-- ===========================================
-- Content service (news, changelog, roadmap)
-- Mirrored from alter-content.sql. Seed is appended by seed-roadmap.sql.
-- ===========================================

-- Content + roadmap schema for content-service (port 8092).
-- Idempotent and transactional. Apply on the live database after the
-- content-service image is deployed (code first, data after).
-- Do not recreate Docker volumes.
--
-- Writes require JWT authority CAP_CONTENT. auth-service only adds that
-- authority after AdminCapability.CONTENT is deployed (T1). Deploy T1 first;
-- until then every content write returns 403.

BEGIN;

CREATE TABLE IF NOT EXISTS content_posts (
    id BIGSERIAL PRIMARY KEY,
    type VARCHAR(16) NOT NULL,
    slug VARCHAR(160) NOT NULL,
    status VARCHAR(16) NOT NULL,
    source_locale VARCHAR(2) NOT NULL,
    version_label VARCHAR(80),
    cover_image_url VARCHAR(500),
    author_id BIGINT NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_content_posts_slug UNIQUE (slug),
    CONSTRAINT content_posts_type_chk CHECK (type IN ('NEWS', 'CHANGELOG')),
    CONSTRAINT content_posts_status_chk CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    CONSTRAINT content_posts_source_locale_chk CHECK (source_locale IN ('en', 'es'))
);

CREATE TABLE IF NOT EXISTS content_post_translations (
    id BIGSERIAL PRIMARY KEY,
    post_id BIGINT NOT NULL REFERENCES content_posts(id) ON DELETE CASCADE,
    locale VARCHAR(2) NOT NULL,
    title TEXT NOT NULL,
    excerpt TEXT,
    body_md TEXT NOT NULL,
    machine_translated BOOLEAN NOT NULL DEFAULT FALSE,
    translated_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uq_content_post_translations_post_locale UNIQUE (post_id, locale),
    CONSTRAINT content_post_translations_locale_chk CHECK (locale IN ('en', 'es'))
);

CREATE TABLE IF NOT EXISTS content_tags (
    id BIGSERIAL PRIMARY KEY,
    slug VARCHAR(40) NOT NULL,
    CONSTRAINT uq_content_tags_slug UNIQUE (slug)
);

CREATE TABLE IF NOT EXISTS content_post_tags (
    id BIGSERIAL PRIMARY KEY,
    post_id BIGINT NOT NULL REFERENCES content_posts(id) ON DELETE CASCADE,
    tag_id BIGINT NOT NULL REFERENCES content_tags(id) ON DELETE CASCADE,
    CONSTRAINT uq_content_post_tags_post_tag UNIQUE (post_id, tag_id)
);

CREATE TABLE IF NOT EXISTS roadmap_phases (
    id BIGSERIAL PRIMARY KEY,
    slug VARCHAR(80) NOT NULL,
    position INT NOT NULL,
    status VARCHAR(16) NOT NULL,
    target_label VARCHAR(80),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_roadmap_phases_slug UNIQUE (slug),
    CONSTRAINT roadmap_phases_status_chk CHECK (status IN ('DONE', 'IN_PROGRESS', 'PLANNED'))
);

CREATE TABLE IF NOT EXISTS roadmap_phase_translations (
    phase_id BIGINT NOT NULL REFERENCES roadmap_phases(id) ON DELETE CASCADE,
    locale VARCHAR(2) NOT NULL,
    title TEXT NOT NULL,
    summary TEXT,
    machine_translated BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (phase_id, locale),
    CONSTRAINT roadmap_phase_translations_locale_chk CHECK (locale IN ('en', 'es'))
);

CREATE TABLE IF NOT EXISTS roadmap_items (
    id BIGSERIAL PRIMARY KEY,
    phase_id BIGINT NOT NULL REFERENCES roadmap_phases(id) ON DELETE CASCADE,
    slug VARCHAR(80) NOT NULL,
    position INT NOT NULL,
    status VARCHAR(16) NOT NULL,
    CONSTRAINT uq_roadmap_items_phase_slug UNIQUE (phase_id, slug),
    CONSTRAINT roadmap_items_status_chk CHECK (status IN ('DONE', 'IN_PROGRESS', 'PLANNED'))
);

CREATE TABLE IF NOT EXISTS roadmap_item_translations (
    item_id BIGINT NOT NULL REFERENCES roadmap_items(id) ON DELETE CASCADE,
    locale VARCHAR(2) NOT NULL,
    title TEXT NOT NULL,
    summary TEXT,
    machine_translated BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (item_id, locale),
    CONSTRAINT roadmap_item_translations_locale_chk CHECK (locale IN ('en', 'es'))
);

CREATE INDEX IF NOT EXISTS idx_content_posts_type_status_published
    ON content_posts (type, status, published_at DESC);
CREATE INDEX IF NOT EXISTS idx_content_post_translations_post
    ON content_post_translations (post_id);
CREATE INDEX IF NOT EXISTS idx_content_post_tags_tag
    ON content_post_tags (tag_id);
CREATE INDEX IF NOT EXISTS idx_roadmap_phases_position
    ON roadmap_phases (position);
CREATE INDEX IF NOT EXISTS idx_roadmap_items_phase_position
    ON roadmap_items (phase_id, position);

COMMIT;


-- Roadmap seed (mirrored from seed-roadmap.sql). Human copy, machine_translated = false.

-- Maintainer roadmap copy, both languages. machine_translated = false.
-- Do not call DeepL for this seed. Idempotent: every insert is ON CONFLICT DO NOTHING.
-- Natural keys: roadmap_phases.slug, roadmap_items (phase_id, slug),
-- translations (phase_id, locale) and (item_id, locale).
-- Foreign keys are resolved with slug subqueries. No hardcoded ids.
--
-- Do NOT apply until content-service is deployed. Back up the database first.
-- Run the script twice and confirm the row counts stay equal.
-- Code first, data after.

BEGIN;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('foundations', 1, 'DONE', 'Jan–Feb 2026', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'Foundations', 'Microservice architecture, secure accounts and the first challenge catalog.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'foundations'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'Cimientos', 'Arquitectura de microservicios, cuentas seguras y el primer catálogo de challenges.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'foundations'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'microservices', 1, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'foundations'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Microservice platform (auth, challenges, submissions) on Docker', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'foundations' AND i.slug = 'microservices'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Plataforma de microservicios (auth, challenges, entregas) sobre Docker', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'foundations' AND i.slug = 'microservices'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'auth-jwt', 2, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'foundations'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Accounts with JWT login and refresh', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'foundations' AND i.slug = 'auth-jwt'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Cuentas con login JWT y refresh', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'foundations' AND i.slug = 'auth-jwt'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'challenge-catalog', 3, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'foundations'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Challenge catalog with categories and difficulty tiers', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'foundations' AND i.slug = 'challenge-catalog'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Catálogo de challenges con categorías y niveles de dificultad', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'foundations' AND i.slug = 'challenge-catalog'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('the-arena', 2, 'DONE', 'Apr 2026', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'The Arena', 'Real evaluation of your APIs, end to end.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'the-arena'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'La Arena', 'Evaluación real de tus APIs, de principio a fin.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'the-arena'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'sandbox-pipeline', 1, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'the-arena'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Sandboxed build and run of your Spring Boot ZIP', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'the-arena' AND i.slug = 'sandbox-pipeline'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Compilación y ejecución aislada de tu ZIP Spring Boot', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'the-arena' AND i.slug = 'sandbox-pipeline'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'http-testing', 2, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'the-arena'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Black-box HTTP tests: functional, performance and design', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'the-arena' AND i.slug = 'http-testing'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Tests HTTP de caja negra: funcionales, rendimiento y diseño', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'the-arena' AND i.slug = 'http-testing'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'ai-review', 3, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'the-arena'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Automatic tips after every submission (not scored)', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'the-arena' AND i.slug = 'ai-review'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Consejos automáticos tras cada entrega (no puntúan)', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'the-arena' AND i.slug = 'ai-review'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'timed-submissions', 4, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'the-arena'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Timed submissions, attempt limits and cooldowns', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'the-arena' AND i.slug = 'timed-submissions'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Entregas cronometradas, límite de intentos y cooldowns', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'the-arena' AND i.slug = 'timed-submissions'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'notifications', 5, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'the-arena'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Real-time notifications and email verification', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'the-arena' AND i.slug = 'notifications'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Notificaciones en tiempo real y verificación de email', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'the-arena' AND i.slug = 'notifications'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('competition', 3, 'DONE', 'Apr–Jun 2026', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'Competition', 'Leaderboards, rankings and ELO.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'competition'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'Competición', 'Leaderboards, rankings y ELO.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'competition'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'xp-elo', 1, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'competition'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'XP levels and ELO rating per submission', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'competition' AND i.slug = 'xp-elo'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Niveles de XP y rating ELO por entrega', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'competition' AND i.slug = 'xp-elo'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'leaderboards', 2, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'competition'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Global, ELO, Level and per-challenge leaderboards', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'competition' AND i.slug = 'leaderboards'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Leaderboards global, ELO, nivel y por challenge', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'competition' AND i.slug = 'leaderboards'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'rank-badges', 3, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'competition'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Global rank badges (TOP 25) on profiles', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'competition' AND i.slug = 'rank-badges'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Insignias de ranking global (TOP 25) en perfiles', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'competition' AND i.slug = 'rank-badges'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'extreme-tier', 4, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'competition'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'EXTREME difficulty tier with expert-level challenges', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'competition' AND i.slug = 'extreme-tier'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Dificultad EXTREME con challenges de nivel experto', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'competition' AND i.slug = 'extreme-tier'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'replay', 5, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'competition'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Submission replay timeline', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'competition' AND i.slug = 'replay'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Replay de la entrega en timeline', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'competition' AND i.slug = 'replay'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('community', 4, 'DONE', 'Jun 2026', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'Community & progression', 'Friends, profiles and rewards for consistency.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'community'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'Comunidad y progresión', 'Amigos, perfiles y recompensas por constancia.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'community'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'friends', 1, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'community'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Friends and public profiles', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'community' AND i.slug = 'friends'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Amistades y perfiles públicos', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'community' AND i.slug = 'friends'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'achievements', 2, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'community'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Achievements and collectible badges', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'community' AND i.slug = 'achievements'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Logros e insignias coleccionables', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'community' AND i.slug = 'achievements'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'weekly-streak', 3, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'community'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Weekly streaks', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'community' AND i.slug = 'weekly-streak'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Rachas semanales', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'community' AND i.slug = 'weekly-streak'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'i18n', 4, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'community'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Full English / Spanish experience', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'community' AND i.slug = 'i18n'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Experiencia completa en inglés y español', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'community' AND i.slug = 'i18n'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'docs-hub', 5, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'community'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Learning docs hub and guided tours', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'community' AND i.slug = 'docs-hub'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Centro de documentación y tours guiados', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'community' AND i.slug = 'docs-hub'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('teachers', 5, 'DONE', 'Apr–Jun 2026', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'For teachers', 'Run your classes inside API Arena.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'teachers'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'Para profesores', 'Lleva tus clases dentro de API Arena.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'teachers'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'teacher-challenges', 1, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'teachers'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Teacher-authored challenges', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'teachers' AND i.slug = 'teacher-challenges'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Challenges creados por el profesor', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'teachers' AND i.slug = 'teacher-challenges'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'groups', 2, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'teachers'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Student groups with co-teachers', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'teachers' AND i.slug = 'groups'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Grupos de alumnos con co-profesor', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'teachers' AND i.slug = 'groups'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'corrections', 3, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'teachers'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Corrections queue, penalties, manual grading and reviews', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'teachers' AND i.slug = 'corrections'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Cola de correcciones, penalizaciones, nota manual y revisiones', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'teachers' AND i.slug = 'corrections'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'zip-download', 4, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'teachers'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Download students'' submitted projects', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'teachers' AND i.slug = 'zip-download'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Descarga de los proyectos entregados por los alumnos', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'teachers' AND i.slug = 'zip-download'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('trust-safety', 6, 'DONE', 'Jul–Aug 2026', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'Trust & safety', 'A secure, privacy-first platform.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'trust-safety'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'Seguridad y confianza', 'Una plataforma segura y respetuosa con tu privacidad.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'trust-safety'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'two-factor', 1, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'trust-safety'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Two-factor authentication', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'trust-safety' AND i.slug = 'two-factor'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Autenticación en dos pasos', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'trust-safety' AND i.slug = 'two-factor'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'admin-console', 2, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'trust-safety'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Admin console with role-based capabilities and moderation', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'trust-safety' AND i.slug = 'admin-console'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Consola de administración con capacidades por rol y moderación', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'trust-safety' AND i.slug = 'admin-console'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'gdpr', 3, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'trust-safety'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'GDPR data export and account deletion', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'trust-safety' AND i.slug = 'gdpr'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Exportación de datos y borrado de cuenta (RGPD)', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'trust-safety' AND i.slug = 'gdpr'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'bot-protection', 4, 'DONE'
FROM roadmap_phases p
WHERE p.slug = 'trust-safety'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Bot protection and rate limiting', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'trust-safety' AND i.slug = 'bot-protection'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Protección anti-bots y limitación de peticiones', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'trust-safety' AND i.slug = 'bot-protection'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('present-python', 7, 'IN_PROGRESS', 'Now', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'Present — Python (FastAPI)', 'Compete with Python: submit FastAPI projects to the arena.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'present-python'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'Presente — Python (FastAPI)', 'Compite con Python: envía proyectos FastAPI a la arena.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'present-python'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'python-runtime', 1, 'IN_PROGRESS'
FROM roadmap_phases p
WHERE p.slug = 'present-python'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Python runtime in the sandbox', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'present-python' AND i.slug = 'python-runtime'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Runtime de Python en el sandbox', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'present-python' AND i.slug = 'python-runtime'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'fastapi-challenges', 2, 'IN_PROGRESS'
FROM roadmap_phases p
WHERE p.slug = 'present-python'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'FastAPI-ready challenges and starter templates', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'present-python' AND i.slug = 'fastapi-challenges'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Challenges y plantillas preparadas para FastAPI', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'present-python' AND i.slug = 'fastapi-challenges'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('multiplayer', 8, 'PLANNED', 'Next', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'Multiplayer', 'Real-time 1v1 duels: same challenge, same clock, best score wins.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'multiplayer'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'Multijugador', 'Duelos 1v1 en tiempo real: mismo challenge, mismo reloj, gana la mejor nota.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'multiplayer'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'duels', 1, 'PLANNED'
FROM roadmap_phases p
WHERE p.slug = 'multiplayer'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', '1v1 real-time duels', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'multiplayer' AND i.slug = 'duels'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Duelos 1v1 en tiempo real', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'multiplayer' AND i.slug = 'duels'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'rooms', 2, 'PLANNED'
FROM roadmap_phases p
WHERE p.slug = 'multiplayer'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Rooms and matchmaking', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'multiplayer' AND i.slug = 'rooms'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Salas y emparejamiento', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'multiplayer' AND i.slug = 'rooms'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('academy', 9, 'PLANNED', 'Later', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'Academy', 'Structured learning paths from zero to production-ready APIs.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'academy'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'Academy', 'Rutas de aprendizaje estructuradas, de cero a APIs listas para producción.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'academy'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'learning-paths', 1, 'PLANNED'
FROM roadmap_phases p
WHERE p.slug = 'academy'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Guided learning paths and lessons', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'academy' AND i.slug = 'learning-paths'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Rutas guiadas y lecciones', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'academy' AND i.slug = 'learning-paths'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'path-progress', 2, 'PLANNED'
FROM roadmap_phases p
WHERE p.slug = 'academy'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Progress tracking per path', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'academy' AND i.slug = 'path-progress'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Seguimiento del progreso por ruta', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'academy' AND i.slug = 'path-progress'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('new-technologies', 10, 'PLANNED', 'Later', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'New technologies', 'More stacks supported in the arena.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'new-technologies'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'Nuevas tecnologías', 'Más stacks soportados en la arena.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'new-technologies'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'nodejs', 1, 'PLANNED'
FROM roadmap_phases p
WHERE p.slug = 'new-technologies'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Node.js support', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'new-technologies' AND i.slug = 'nodejs'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Soporte para Node.js', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'new-technologies' AND i.slug = 'nodejs'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('mobile-app', 11, 'PLANNED', 'Later', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'Mobile app', 'Your stats, social feed and notifications in your pocket.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'mobile-app'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'App móvil', 'Tus estadísticas, el feed social y las notificaciones en el bolsillo.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'mobile-app'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'mobile-stats', 1, 'PLANNED'
FROM roadmap_phases p
WHERE p.slug = 'mobile-app'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Stats and progress', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'mobile-app' AND i.slug = 'mobile-stats'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Estadísticas y progreso', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'mobile-app' AND i.slug = 'mobile-stats'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'mobile-social', 2, 'PLANNED'
FROM roadmap_phases p
WHERE p.slug = 'mobile-app'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Social feed and reactions', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'mobile-app' AND i.slug = 'mobile-social'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Feed social y reacciones', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'mobile-app' AND i.slug = 'mobile-social'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'mobile-notifications', 3, 'PLANNED'
FROM roadmap_phases p
WHERE p.slug = 'mobile-app'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Push notifications', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'mobile-app' AND i.slug = 'mobile-notifications'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Notificaciones push', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'mobile-app' AND i.slug = 'mobile-notifications'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_phases (slug, position, status, target_label, created_at, updated_at)
VALUES ('linkedin', 12, 'PLANNED', 'Later', NOW(), NOW())
ON CONFLICT (slug) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'en', 'LinkedIn integration', 'Show your API Arena achievements on your professional profile.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'linkedin'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_phase_translations (phase_id, locale, title, summary, machine_translated)
SELECT p.id, 'es', 'Integración con LinkedIn', 'Muestra tus logros de API Arena en tu perfil profesional.', FALSE
FROM roadmap_phases p
WHERE p.slug = 'linkedin'
ON CONFLICT (phase_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'linkedin-link', 1, 'PLANNED'
FROM roadmap_phases p
WHERE p.slug = 'linkedin'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Link your LinkedIn to your API Arena profile', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'linkedin' AND i.slug = 'linkedin-link'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Vincula tu LinkedIn a tu perfil de API Arena', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'linkedin' AND i.slug = 'linkedin-link'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_items (phase_id, slug, position, status)
SELECT p.id, 'linkedin-share', 2, 'PLANNED'
FROM roadmap_phases p
WHERE p.slug = 'linkedin'
ON CONFLICT (phase_id, slug) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'en', 'Share achievements and results on LinkedIn', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'linkedin' AND i.slug = 'linkedin-share'
ON CONFLICT (item_id, locale) DO NOTHING;

INSERT INTO roadmap_item_translations (item_id, locale, title, summary, machine_translated)
SELECT i.id, 'es', 'Comparte logros y resultados en LinkedIn', NULL, FALSE
FROM roadmap_items i
JOIN roadmap_phases p ON p.id = i.phase_id
WHERE p.slug = 'linkedin' AND i.slug = 'linkedin-share'
ON CONFLICT (item_id, locale) DO NOTHING;

COMMIT;

-- Verificacion
SELECT 'Database initialized successfully!' as status;

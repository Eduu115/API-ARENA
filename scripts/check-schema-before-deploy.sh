#!/usr/bin/env bash
# Refuse to deploy when a service that validates its schema would not find a
# table it maps.
#
# With spring.jpa.hibernate.ddl-auto=validate, Hibernate stops the service at
# boot if a mapped table is missing. On 2026-12-09 PR #128 was merged before
# docker/postgres/create-challenge-required-endpoints.sql was applied and
# challenge-service crash-looped for ~6 min ("missing table
# [challenge_required_endpoint_attrs]") until the table was created by hand.
#
# The expected tables come from the code, so there is no list to keep in sync:
#   1. Services: docker-compose.yml (no interpolation, .env is not needed). The
#      effective ddl-auto is the compose environment (SPRING_JPA_HIBERNATE_DDL_AUTO)
#      or else application.properties, as Spring resolves it. Only "validate"
#      services are checked: "update" creates its tables, "none" checks nothing.
#   2. Tables: @Table, @CollectionTable, @JoinTable and @SecondaryTable names in
#      src/main/java of those services; an @Entity without a name uses its
#      class name. Names go through Spring Boot's default physical naming
#      (camelCase -> snake_case, lower case).
#   3. Database: one read-only query (to_regclass) in apiarena-postgres.
# Columns are not checked.
#
# Read-only: the session runs with default_transaction_read_only=on.
#
# Usage:
#   scripts/check-schema-before-deploy.sh             # against POSTGRES_DB
#   scripts/check-schema-before-deploy.sh --db NAME   # e.g. apiarena_migration_test
#   scripts/check-schema-before-deploy.sh --list      # only print the expected tables
#
# Exit: 0 every table exists, 1 a table is missing, 2 the check itself failed.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PG_CONTAINER="${PG_CONTAINER:-apiarena-postgres}"
DB=""
LIST_ONLY=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --db)   DB="${2:?--db needs a database name}"; shift 2 ;;
        --list) LIST_ONLY=1; shift ;;
        -h|--help)
            sed -n '2,/^set -euo/p' "$0" | sed '$d; s/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "error: unknown option $1" >&2
            exit 2
            ;;
    esac
done

extractor="$(cat <<'PY'
import json, os, re, sys

root = sys.argv[1]
cfg = json.load(sys.stdin)
failed = False


def err(msg):
    global failed
    failed = True
    print(f"error: {msg}", file=sys.stderr)


def norm(key):
    # Spring relaxed binding: SPRING_JPA_HIBERNATE_DDL_AUTO == spring.jpa.hibernate.ddl-auto
    return re.sub(r"[-_.]", "", key).lower()


DDL_AUTO = norm("spring.jpa.hibernate.ddl-auto")
NAMING = norm("spring.jpa.hibernate.naming.physical-strategy")
DEFAULT_NAMING = "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"


def compose_env(svc):
    env = svc.get("environment") or {}
    if isinstance(env, list):
        env = dict((e.split("=", 1) + [""])[:2] for e in env)
    out = {}
    for k, v in env.items():
        v = "" if v is None else str(v).strip()
        m = re.fullmatch(r"\$\{\w+(?::?-([^}]*))?\}", v)
        if m:  # not interpolated: keep the default, if any
            if m.group(1) is None:
                continue
            v = m.group(1)
        out[norm(k)] = v
    return out


def properties(path):
    out = {}
    if os.path.isfile(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line or line[0] in "#!":
                    continue
                m = re.match(r"([^=:\s]+)\s*[=:]\s*(.*)", line)
                if m:
                    out[norm(m.group(1))] = m.group(2).strip()
    return out


TOKENS = re.compile(r'"(?:\\.|[^"\\])*"|/\*.*?\*/|//[^\n]*', re.S)


def strip_comments(src):
    return TOKENS.sub(lambda m: m.group(0) if m.group(0)[0] == '"' else " ", src)


def annotation_args(src, i):
    """Text inside the parentheses that follow position i, or None."""
    while i < len(src) and src[i].isspace():
        i += 1
    if i >= len(src) or src[i] != "(":
        return None
    depth, j = 0, i
    while j < len(src):
        c = src[j]
        if c == '"':
            j = TOKENS.match(src, j).end()
            continue
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return src[i + 1:j]
        j += 1
    return None


def top_level_attrs(args):
    """name/schema attributes of this annotation, ignoring nested ones."""
    flat, depth, j = [], 0, 0
    while j < len(args):
        c = args[j]
        if c == '"':
            end = TOKENS.match(args, j).end()
            if depth == 0:
                flat.append(args[j:end])
            j = end
            continue
        if c in "({":
            depth += 1
        elif c in ")}":
            depth -= 1
        elif depth == 0:
            flat.append(c)
        j += 1
    flat = "".join(flat)
    attrs = {}
    for key in ("name", "schema", "catalog"):
        m = re.search(r"\b" + key + r"\s*=\s*([^,]+)", flat)
        if m:
            attrs[key] = m.group(1).strip()
    return attrs


def physical(name):
    # CamelCaseToUnderscoresNamingStrategy (Spring Boot default)
    if name[:1] in "`\"":
        return name.strip("`\"")
    s = name.replace(".", "_")
    out = []
    for i, c in enumerate(s):
        if 0 < i < len(s) - 1 and s[i - 1].islower() and c.isupper() and s[i + 1].islower():
            out.append("_")
        out.append(c)
    return "".join(out).lower()


ANN = re.compile(r"@(?:(?:jakarta|javax)\.persistence\.)?(Entity|Table|CollectionTable|JoinTable|SecondaryTable)\b")


def tables_in(path, rel):
    src = strip_comments(open(path, encoding="utf-8").read())
    found = {}
    entity_name, table_named = None, False
    for m in ANN.finditer(src):
        kind = m.group(1)
        args = annotation_args(src, m.end())
        attrs = top_level_attrs(args) if args is not None else {}
        if kind == "Entity":
            cls = re.search(r"\b(?:class|record)\s+(\w+)", src[m.end():])
            entity_name = attrs.get("name") or (cls.group(1) if cls else None)
            continue
        if "schema" in attrs or "catalog" in attrs:
            err(f"{rel}: @{kind} with schema/catalog is not supported by this check")
            continue
        name = attrs.get("name")
        if kind == "Table":
            if name is None:
                continue  # default name, filled in below
            table_named = True
        if name is None:
            print(f"warning: {rel}: @{kind} without a name is not checked", file=sys.stderr)
            continue
        if not re.fullmatch(r'"[^"\\]+"', name):
            err(f"{rel}: @{kind}(name = {name}) is not a string literal")
            continue
        found[physical(name[1:-1])] = rel
    if entity_name is not None and not table_named:
        found.setdefault(physical(entity_name.strip('"')), rel)
    for ann, owner in (("ElementCollection", "CollectionTable"),):
        if len(re.findall(r"@" + ann + r"\b", src)) > len(re.findall(r"@" + owner + r"\b", src)):
            print(f"warning: {rel}: @{ann} without @{owner} is not checked", file=sys.stderr)
    owning_m2m = [a for a in re.finditer(r"@ManyToMany\b", src)
                  if "mappedBy" not in (annotation_args(src, a.end()) or "")]
    if len(owning_m2m) > len(re.findall(r"@JoinTable\b", src)):
        print(f"warning: {rel}: @ManyToMany without @JoinTable is not checked", file=sys.stderr)
    return found


for svc_name, svc in sorted((cfg.get("services") or {}).items()):
    ctx = (svc.get("build") or {}).get("context")
    if not ctx:
        continue
    ctx = ctx if os.path.isabs(ctx) else os.path.join(root, ctx)
    props = properties(os.path.join(ctx, "src/main/resources/application.properties"))
    env = compose_env(svc)
    ddl = (env.get(DDL_AUTO) or props.get(DDL_AUTO) or "").lower()
    if ddl != "validate":
        continue
    naming = env.get(NAMING) or props.get(NAMING) or DEFAULT_NAMING
    if naming != DEFAULT_NAMING:
        err(f"{svc_name}: physical naming strategy {naming} is not supported by this check")
        continue
    java_root = os.path.join(ctx, "src/main/java")
    tables = {}
    for dirpath, _, files in os.walk(java_root):
        for fn in sorted(files):
            if fn.endswith(".java"):
                path = os.path.join(dirpath, fn)
                rel = os.path.relpath(path, root)
                for t, r in tables_in(path, rel).items():
                    tables.setdefault(t, r)
    if not tables:
        err(f"{svc_name}: ddl-auto=validate but no mapped table found under {os.path.relpath(java_root, root)}")
    for t, rel in sorted(tables.items()):
        if not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", t):
            err(f"{svc_name}: unexpected table name {t!r} in {rel}")
            continue
        print(f"{svc_name}\t{t}\t{rel}")

sys.exit(2 if failed else 0)
PY
)"

if ! compose_json="$(docker compose --project-directory "$ROOT" -f "$ROOT/docker-compose.yml" \
        config --no-interpolate --format json)"; then
    echo "error: docker compose config failed; the schema was not checked" >&2
    exit 2
fi
if ! expected="$(python3 -c "$extractor" "$ROOT" <<<"$compose_json")"; then
    echo "error: could not derive the expected tables; the schema was not checked" >&2
    exit 2
fi

if [[ -z "$expected" ]]; then
    echo "ok: no service runs with ddl-auto=validate; nothing to check"
    exit 0
fi

if (( LIST_ONLY )); then
    printf 'service\ttable\tmapped in\n%s\n' "$expected"
    exit 0
fi

# Names are [A-Za-z0-9_] only (checked above), so quoting them inline is safe.
array="$(cut -f2 <<<"$expected" | sort -u | sed "s/.*/'&'/" | paste -sd, -)"
sql="SELECT current_database();
SELECT t FROM unnest(ARRAY[$array]::text[]) AS t WHERE to_regclass(quote_ident(t)) IS NULL ORDER BY t;"

if ! result="$(docker exec -i \
        -e PGOPTIONS='-c default_transaction_read_only=on' \
        -e GUARD_DB="$DB" \
        "$PG_CONTAINER" \
        sh -c 'exec psql -X -q -At -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "${GUARD_DB:-$POSTGRES_DB}"' \
        <<<"$sql")"; then
    echo "error: could not query the database in ${PG_CONTAINER}; the schema was not checked" >&2
    exit 2
fi

db_name="$(head -n1 <<<"$result")"
missing="$(tail -n +2 <<<"$result")"

while IFS=$'\t' read -r svc _ _; do
    echo "checked: ${svc} ($(awk -F'\t' -v s="$svc" '$1 == s' <<<"$expected" | wc -l) tables, ddl-auto=validate)"
done < <(sort -u -t$'\t' -k1,1 <<<"$expected")

if [[ -z "$missing" ]]; then
    echo "ok: every table mapped by a validate service exists in ${db_name}"
    exit 0
fi

# The migration that creates a table: create-*.sql first, then any other
# migration, then init-db.sql alone (which means nobody wrote one).
creator() {
    local table="$1" pattern files
    pattern="create[[:space:]]+table[[:space:]]+(if[[:space:]]+not[[:space:]]+exists[[:space:]]+)?(public\.)?\"?${table}\"?[[:space:](]"
    files="$(cd "$ROOT" && grep -lizE "$pattern" docker/postgres/create-*.sql 2>/dev/null || true)"
    if [[ -z "$files" ]]; then
        files="$(cd "$ROOT" && grep -lizE "$pattern" docker/postgres/*.sql 2>/dev/null \
            | grep -v -e '/init-db\.sql$' -e '/rollback-' || true)"
    fi
    if [[ -n "$files" ]]; then
        echo "create it with $(paste -sd' ' <<<"$files" | sed 's/ / or /g')"
    elif (cd "$ROOT" && grep -qizE "$pattern" docker/postgres/init-db.sql 2>/dev/null); then
        echo "only docker/postgres/init-db.sql creates it: write a docker/postgres/create-*.sql migration"
    else
        echo "no script in docker/postgres creates it: write a docker/postgres/create-*.sql migration"
    fi
}

while read -r table; do
    hint="$(creator "$table")"
    while IFS=$'\t' read -r svc _ rel; do
        msg="${svc} maps table ${table} (${rel}) but it is missing in database ${db_name}; ${hint}"
        echo "FAIL: ${msg}" >&2
        if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
            echo "::error title=Missing table ${table}::${msg}"
        fi
    done < <(awk -F'\t' -v t="$table" '$2 == t' <<<"$expected")
done <<<"$missing"

cat >&2 <<'EOF'

The service would crash-loop at boot (ddl-auto=validate). Apply the migration
first (backup and rehearsal: .cursor/rules/api-arena-db-backup-and-migrations.mdc):
  docker exec -i apiarena-postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < docker/postgres/<script>.sql
then run the deploy again.
EOF
exit 1

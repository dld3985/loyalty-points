#!/bin/sh
# Runs once, as the PostgreSQL superuser, when the data directory is first initialised.
# Creates the two roles the service uses and the schema they share:
#   loyalty_owner  owns the schema; used only by the migration job
#   loyalty_app    used by the running service; table privileges are granted by the migrations
# Passwords come from *_FILE (mounted secrets) or, failing that, from the plain variable.
#
# The image's entrypoint executes this file if it is executable and sources it if it is not,
# and a checkout can lose the executable bit. The parentheses make the two cases the same:
# nothing set or defined here reaches the entrypoint.
(
set -eu

secret() {
    file_var="$1_FILE"
    eval "file=\${$file_var:-}"
    if [ -n "$file" ]; then
        cat "$file"
    else
        eval "printf '%s' \"\${$1:?$1 or $file_var must be set}\""
    fi
}

OWNER_PW="$(secret LOYALTY_DB_OWNER_PASSWORD)"
APP_PW="$(secret LOYALTY_DB_APP_PASSWORD)"

# Bounds on the service's own role: its longest statement, its longest wait for a lock, and
# how long it may sit idle inside a transaction. A variable that is not set takes the default.
STATEMENT_TIMEOUT="${LOYALTY_DB_STATEMENT_TIMEOUT:-10s}"
LOCK_TIMEOUT="${LOYALTY_DB_LOCK_TIMEOUT:-5s}"
IDLE_TIMEOUT="${LOYALTY_DB_IDLE_IN_TRANSACTION_TIMEOUT:-30s}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
     -v owner_pw="$OWNER_PW" -v app_pw="$APP_PW" \
     -v statement_timeout="$STATEMENT_TIMEOUT" -v lock_timeout="$LOCK_TIMEOUT" \
     -v idle_timeout="$IDLE_TIMEOUT" <<'SQL'
CREATE ROLE loyalty_owner LOGIN PASSWORD :'owner_pw';
CREATE ROLE loyalty_app   LOGIN PASSWORD :'app_pw';

REVOKE ALL ON DATABASE :"DBNAME" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"DBNAME" TO loyalty_owner, loyalty_app;
REVOKE ALL ON SCHEMA public FROM PUBLIC;

CREATE SCHEMA loyalty AUTHORIZATION loyalty_owner;
GRANT USAGE ON SCHEMA loyalty TO loyalty_app;

ALTER ROLE loyalty_owner SET search_path = loyalty;
ALTER ROLE loyalty_app   SET search_path = loyalty;

-- Bound how long the service can wait on, or hold, anything.
ALTER ROLE loyalty_app SET statement_timeout = :'statement_timeout';
ALTER ROLE loyalty_app SET lock_timeout = :'lock_timeout';
ALTER ROLE loyalty_app SET idle_in_transaction_session_timeout = :'idle_timeout';
SQL
)

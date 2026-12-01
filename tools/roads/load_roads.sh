#!/usr/bin/env bash
# Loads one country's major roads into the database, from the server.
#
#   sudo bash load_roads.sh <path>/<CC>-load.sql
#
# <CC>-load.sql and <CC>-roads.csv come from import_roads.py and must sit in
# the same folder. The script replaces that country's rows in ONE transaction
# and aborts, changing nothing, if the loaded row count does not match the
# file. It WRITES to the production database, unlike the read-only checks used
# elsewhere in the runbooks, so read the report from import_roads.py first.
#
# The connection details come from the server's env file, the same way the
# application reads them; nothing is printed.
set -euo pipefail

sql="${1:?usage: sudo bash load_roads.sh <path>/<CC>-load.sql}"
[ -f "$sql" ] || { echo "No such file: $sql" >&2; exit 1; }

env_file="${ROOST_ENV_FILE:-/etc/roost/env}"
get() { grep -E "^$1=" "$env_file" | head -1 | cut -d= -f2- | sed -e 's/^"//' -e 's/"$//'; }

url=$(get SPRING_DATASOURCE_URL)
u=${url#jdbc:postgresql://}
u=${u%%\?*}
export PGHOST=${u%%:*}
r=${u#*:}
export PGPORT=${r%%/*}
export PGDATABASE=${r#*/}
PGUSER=$(get SPRING_DATASOURCE_USERNAME); export PGUSER
PGPASSWORD=$(get SPRING_DATASOURCE_PASSWORD); export PGPASSWORD
export PGSSLMODE=require

# \copy reads the CSV relative to where psql runs.
cd "$(dirname "$sql")"
psql -X -v ON_ERROR_STOP=1 -f "$(basename "$sql")"

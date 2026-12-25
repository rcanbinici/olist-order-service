#!/usr/bin/env bash
# Saves the query plan of each list scenario on the imported database in perf/explain/<label>/.
#
#   perf/explain/explain.sh <label>
#
# queries/ holds the statements Hibernate generates, with the parameters of the scenario filled in.
set -euo pipefail
cd "$(dirname "$0")"

label=${1:?Usage: perf/explain/explain.sh <label>}
mkdir -p "$label"

# EXPLAIN ANALYZE executes the statement, so the session is read-only.
plan() {
	docker compose exec -T postgres sh -c \
		'PGOPTIONS="-c default_transaction_read_only=on" psql -X -e -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d orders' < "$1"
}

for query in queries/*.sql; do
	scenario=$(basename "$query" .sql)
	# The first run fills the cache; only the second one is kept.
	plan "$query" > /dev/null
	plan "$query" > "$label/$scenario.txt"
	echo "$label/$scenario.txt"
done

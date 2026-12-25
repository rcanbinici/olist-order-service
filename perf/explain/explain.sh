#!/usr/bin/env bash
# Runs a set of queries on the imported database and saves their plans.
#
#   perf/explain/explain.sh <queries> [<output>]
#
# Reads perf/explain/queries/<queries>/ and writes to perf/explain/<output>/, by default the name of the query set.
# The queries are the statements Hibernate generated at that time, with the parameters of the scenario filled in.
set -euo pipefail
cd "$(dirname "$0")"

queries=${1:?Usage: perf/explain/explain.sh <queries> [<output>]}
output=${2:-$queries}
[ -d "queries/$queries" ] || { echo "No queries in perf/explain/queries/$queries" >&2; exit 1; }
if compgen -G "$output/*.txt" > /dev/null; then
	echo "perf/explain/$output already contains plans; use a new output name: explain.sh $queries <output>" >&2
	exit 1
fi
mkdir -p "$output"

# EXPLAIN ANALYZE executes the statement, so the session is read-only.
plan() {
	docker compose exec -T postgres sh -c \
		'PGOPTIONS="-c default_transaction_read_only=on" psql -X -e -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d orders' < "$1"
}

for query in queries/"$queries"/*.sql; do
	scenario=$(basename "$query" .sql)
	# The first run fills the cache; only the second one is kept.
	plan "$query" > /dev/null
	plan "$query" > "$output/$scenario.txt"
	echo "$output/$scenario.txt"
done

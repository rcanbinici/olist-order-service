#!/usr/bin/env bash
# Runs scenarios against the running application and saves k6's summaries in perf/results/<label>/.
#
#   perf/run.sh <label> [scenario...]     without a scenario: all of them
#
# RUNS (3), PAUSE (15), WARMUP_SECONDS (30), MEASURED_SECONDS (90) and RATE (perf/rates.env) can be overridden.
set -euo pipefail
cd "$(dirname "$0")/.."

label=${1:?Usage: perf/run.sh <label> [scenario...]}
shift
scenarios=("$@")
if [ ${#scenarios[@]} -eq 0 ]; then
	scenarios=(detail-admin detail-customer list-all list-status list-dates list-customer list-seller list-deep)
fi
runs=${RUNS:-3}
pause=${PAUSE:-15}
results=perf/results/$label
mkdir -p "$results"

rate_of() {
	if [ -n "${RATE:-}" ]; then
		echo "$RATE"
	else
		sed -n "s/^$1=//p" perf/rates.env
	fi
}

# Check everything first, so a long series does not stop halfway.
for scenario in "${scenarios[@]}"; do
	[ -f "perf/scenarios/$scenario.js" ] || { echo "Unknown scenario: $scenario" >&2; exit 1; }
	[ -n "$(rate_of "$scenario")" ] || { echo "No rate for $scenario in perf/rates.env" >&2; exit 1; }
	for ((run = 1; run <= runs; run++)); do
		file=$results/$scenario-$run.json
		[ ! -e "$file" ] || { echo "$file exists; use another label or delete it" >&2; exit 1; }
	done
done

# Every scenario once, then all again: a laptop that gets hotter slows all scenarios, not only the last ones.
for ((run = 1; run <= runs; run++)); do
	for scenario in "${scenarios[@]}"; do
		rate=$(rate_of "$scenario")
		echo "[$(date +%H:%M:%S)] round $run/$runs: $scenario at $rate/s"
		k6 run --quiet --no-usage-report -e RATE="$rate" -e RESULT_FILE="$results/$scenario-$run.json" \
			-e WARMUP_SECONDS="${WARMUP_SECONDS:-30}" -e MEASURED_SECONDS="${MEASURED_SECONDS:-90}" \
			"perf/scenarios/$scenario.js"
		sleep "$pause"
	done
done

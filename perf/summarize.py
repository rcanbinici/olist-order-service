"""Prints the median of the runs of each scenario as a Markdown table.

python perf/summarize.py baseline [another-label...]
"""

import json
import re
import sys
from pathlib import Path
from statistics import median

RESULTS = Path(__file__).parent / "results"
SCENARIOS = ["detail-admin", "detail-customer", "list-all", "list-status", "list-dates", "list-customer",
             "list-seller", "list-deep"]


def read_run(file):
    summary = json.loads(file.read_text(encoding="utf-8"))
    seconds = summary["run"]["measuredSeconds"]

    def values(metric):
        return summary["metrics"][metric + "{phase:measured}"]["values"]

    duration = values("http_req_duration")
    return {
        "rate": summary["run"]["rate"],
        "p50": duration["med"],
        "p95": duration["p(95)"],
        "p99": duration["p(99)"],
        # Not k6's own rate, which also counts the seconds of the warm-up.
        "throughput": values("http_reqs")["count"] / seconds,
        "errors": values("request_errors")["rate"] * 100,
        "dropped": values("dropped_iterations")["count"],
    }


def main(labels):
    print("| Scenario | Label | Runs | Rate/s | Served/s | p50 ms | p95 ms | p95 min-max | p99 ms | Errors | Dropped |")
    print("|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|")
    for scenario in SCENARIOS:
        for label in labels:
            files = [file for file in sorted((RESULTS / label).glob(f"{scenario}-*.json"))
                     if re.fullmatch(rf"{scenario}-\d+\.json", file.name)]
            if not files:
                continue
            runs = [read_run(file) for file in files]
            rates = {run["rate"] for run in runs}
            if len(rates) > 1:
                sys.exit(f"{scenario} ({label}) was run at different rates: {sorted(rates)}")

            def mid(key):
                return median(run[key] for run in runs)

            p95 = [run["p95"] for run in runs]
            print(f"| {scenario} | {label} | {len(runs)} | {rates.pop()} | {mid('throughput'):.1f} "
                  f"| {mid('p50'):.1f} | {mid('p95'):.1f} | {min(p95):.1f}-{max(p95):.1f} | {mid('p99'):.1f} "
                  f"| {mid('errors'):.2f} % | {sum(run['dropped'] for run in runs)} |")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1:])

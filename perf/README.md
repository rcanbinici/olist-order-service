# Load tests

[k6](https://k6.io) scripts that measure the read endpoints on the imported Olist data. The results are in
[docs/performance.md](../docs/performance.md).

| Path | Purpose |
|---|---|
| `scenarios/` | One script per scenario: a warm-up, then a measured stage, both at a constant request rate |
| `ramp.js` | Raises the rate step by step to find the maximum of an endpoint group |
| `rates.env` | The fixed rate of each scenario |
| `run.sh` | Runs scenarios several times and saves k6's summaries in `results/<label>/` (not committed) |
| `summarize.py` | Prints the median of the runs as a Markdown table |
| `snapshot.py` | Saves API responses, to prove that an optimisation does not change them |
| `explain/` | The SQL of the list scenarios and their query plans |
| `lib/` | Shared code, and the request of each list scenario (`requests.json`) |

## Scenarios

| Scenario | Request | User | Rate/s |
|---|---|---|---:|
| `detail-admin` | `GET /api/orders/{id}`, 1,000 orders | `admin1` | 400 |
| `detail-customer` | `GET /api/orders/{id}`, the customer's own 17 orders | `customer1` | 400 |
| `list-all` | `GET /api/orders?page=0&size=20` | `admin1` | 20 |
| `list-status` | `GET /api/orders?status=shipped&size=20` | `admin1` | 20 |
| `list-dates` | `GET /api/orders?purchasedFrom=2018-01-01T00:00:00Z&purchasedTo=2018-02-01T00:00:00Z` | `admin1` | 20 |
| `list-customer` | `GET /api/orders` | `customer1` | 20 |
| `list-seller` | `GET /api/orders` | `seller1` | 20 |
| `list-deep` | `GET /api/orders?page=4000&size=20` | `admin1` | 10 |

**Order ids of `detail-admin`:** `setup()` reads 50 evenly spaced pages of 20 orders from the whole list, page
`i * floor(totalPages / 50)` for `i` from 0 to 49. The list has a stable order, so every run uses the same 1,000 ids
as long as no order is added. Each request then picks one of them at random.

**Rates:** half of the highest rate that the unoptimised application served with p95 < 200 ms and errors < 1 %, so
the baseline is not overloaded. The ramp found 800/s for the order detail and 40/s for the list. `list-deep` is
much more expensive than the other lists: at 20/s it was already at its limit (p95 242 ms), so it has a lower rate of
its own. **Do not change the rates**: a before/after comparison is only valid at the same rates.

A request with a status other than 200, or without the expected JSON, counts as an error. *Dropped* requests were
never sent, because all 100 virtual users were still waiting for a response; they show overload.

## Run

Needs k6 2.x installed on the host (in a container, the token issuer would have another host name and every request
would be answered with 401), Python 3, and the imported data. On Windows, use Git Bash. Close other programs and plug
the laptop in.

1. Start the application with exactly this command. It turns on the optimising JIT compiler, which `spring-boot:run`
   turns off by default, and fixes the heap size:

   ```bash
   docker compose up -d
   ./mvnw spring-boot:run -Dspring-boot.run.optimizedLaunch=false -Dspring-boot.run.jvmArguments="-Xms1g -Xmx1g"
   ```

2. Run the ramps. They find the maximum rates, and they also warm up the JVM for the measurement:

   ```bash
   k6 run -e GROUP=list-all -e STEPS=30,35,40,45 perf/ramp.js
   k6 run -e GROUP=detail -e STEPS=600,800,900,1000,1100,1200,1400 perf/ramp.js
   ```

   These steps are for the baseline. The optimised application needs higher ones: `160,200,220,240,260,280,320` for
   the list and `2000,2500,3000,3500,4000,4500,5000` for the detail.

3. Run all scenarios three times, about one hour, and print the table. The order is round-robin (every scenario once,
   then all again), so that a laptop that gets hotter slows all scenarios and not only the last ones:

   ```bash
   bash perf/run.sh after
   python perf/summarize.py baseline after
   ```

   A single scenario: `bash perf/run.sh test list-all`. `RUNS`, `PAUSE`, `WARMUP_SECONDS`, `MEASURED_SECONDS` and `RATE`
   can be set as environment variables. A run must finish within four minutes, because the access token lives for
   five.

   To measure the order detail without the cache, start the application with
   `-Dspring-boot.run.arguments="--spring.cache.type=none"` in addition, and then run:

   ```bash
   bash perf/run.sh after-no-cache detail-admin detail-customer
   ```

4. Check that the responses are the same as before; `diff` prints nothing if they are. Orders that were created or
   changed in between show up as a difference:

   ```bash
   python perf/snapshot.py after
   diff -r perf/results/snapshots/baseline perf/results/snapshots/after
   ```

5. Save the query plans. The first argument is a set of queries in `explain/queries/`, the second the output folder in
   `explain/`; without it, the output has the name of the query set:

   ```bash
   bash perf/explain/explain.sh after after-rerun
   ```

   The script refuses to write into a folder that already contains plans, so the saved plans of `baseline` and `after`
   stay as they are. Running the baseline queries on today's database also needs a new output name, for example
   `explain.sh baseline baseline-rerun`: the indexes of migration V5 change their plans.

   The queries are the SQL that Hibernate generated at that time. If it has changed, put the new SQL into a new folder
   in `explain/queries/`. The application logs it with `--logging.level.org.hibernate.SQL=debug`.

# Performance

How fast the read endpoints are on the imported Olist data (99,443 orders). The tools and the exact commands are in
[perf/README.md](../perf/README.md).

## Baseline

The application before any optimisation, measured on 25 December 2026.

### Setup

| | |
|---|---|
| CPU | Intel Core i7-6700HQ, 4 cores / 8 threads, 2.60 GHz |
| RAM | 16 GB, of which Docker Desktop can use 7.7 GB |
| OS | Windows 10 Home 22H2 (build 19045), power mode "Best performance", plugged in |
| Java | Temurin 25.0.5.1, `-Xms1g -Xmx1g`, all JIT compilers on |
| PostgreSQL | 17.12 in Docker, default settings (`shared_buffers` 128 MB, `work_mem` 4 MB) |
| k6 | 2.4.0, on the host |

k6, the application, PostgreSQL and Keycloak share this one laptop. The numbers are for comparing before and after,
not for the capacity of a server. All data fits into PostgreSQL's cache, so they do not include disk reads of tables.

### Maximum rate

The highest rate with p95 < 200 ms and errors < 1 %, held for 20 seconds per step:

| Endpoint | Highest rate | Next step |
|---|---|---|
| `GET /api/orders/{id}` | **800/s** (p95 79 ms) | 900/s: p95 248 ms, and only 892/s could be sent |
| `GET /api/orders?page=0&size=20` | **40/s** (p95 177 and 198 ms in two ramps) | 45/s: p95 505 and 664 ms |

### Latency at a fixed rate

Each run has a 30 s warm-up and 90 s of measurement at a constant rate, about half of the maximum. The table shows
the median of three runs, which were made round-robin. No request failed and none was dropped.

| Scenario | Rate/s | Served/s | p50 ms | p95 ms | p95 min-max | p99 ms | Errors |
|---|---:|---:|---:|---:|---:|---:|---:|
| detail-admin | 400 | 400.0 | 7.0 | 9.0 | 9.0-10.0 | 13.0 | 0.00 % |
| detail-customer | 400 | 400.0 | 7.0 | 10.0 | 9.0-37.8 | 19.1 | 0.00 % |
| list-all | 20 | 20.0 | 80.9 | 96.0 | 94.9-103.3 | 107.0 | 0.00 % |
| list-status | 20 | 20.0 | 53.8 | 64.3 | 63.5-64.4 | 73.5 | 0.00 % |
| list-dates | 20 | 20.0 | 67.5 | 76.1 | 76.0-76.5 | 86.8 | 0.00 % |
| list-customer | 20 | 20.0 | 27.5 | 31.5 | 31.4-31.6 | 33.6 | 0.00 % |
| list-seller | 20 | 20.0 | 58.1 | 67.6 | 66.9-68.0 | 76.0 | 0.00 % |
| list-deep | 10 | 10.0 | 155.6 | 186.5 | 175.3-196.5 | 209.5 | 0.00 % |

A few runs had a short stall of unknown cause: the first run of `detail-customer` (p95 37.8 ms instead of 9-10 ms),
and the p99 of one run each of `list-all` (443 ms), `list-status` (139 ms) and `list-deep` (592 ms). The medians are
not affected.

### SQL statements per request

`QueryCountIT` pins these numbers.

| Request | Statements | In the test |
|---|---|---:|
| Order detail | order, lines, payments + one per different product + one per different category | 8 (3 products, 2 categories) |
| List, full page of 20 | page, count + the lines of each order | 22 |
| List of a customer, page not full | page + the lines of each order; no count is needed | 7 (6 orders) |
| List of a seller, full page of 20 | page, count + the lines of each order | 22 |

`list-customer` runs 18 statements for its 17 orders. They are all fast index lookups (0.3 ms for the page query), and
the request still takes 27.5 ms: about 1.5 ms per statement is the price of going to the database and back.

### Query plans

Execution times from the plans in [perf/explain/baseline](../perf/explain/baseline). They come from single
executions and vary by up to a factor of two, so the kind of work matters more than the exact time.

| Scenario | Page query | Count query | Slow nodes |
|---|---:|---:|---|
| list-all | 37 ms | 20 ms | Parallel sequential scan and sort of all 99,443 orders to return 20; the count scans the table again |
| list-status | 12 ms | 13 ms | Two sequential scans; each reads 99,443 orders and discards 98,336 |
| list-dates | 19 ms | 19 ms | Two sequential scans; each discards 92,202 orders |
| list-customer | 0.3 ms | none | None: index scan on `ix_orders_customer_id_purchased_at` |
| list-seller | 33 ms | 31 ms | Hash semi join with a sequential scan of all orders for the seller's 1,854, twice |
| list-deep | 151 ms | 27 ms | Sort of all orders that does not fit into `work_mem` and uses 20 MB on disk, to skip 80,000 rows |

There is no index that starts with `purchased_at` or `status`, so every list except a customer's reads the whole
`orders` table (2,617 pages, 20 MB) twice. For these lists the planner's row estimates are close to the real
numbers (at worst 945 for 1,107 shipped orders), so outdated statistics are not the problem. For `list-customer` it
expects 1 order instead of 17, because hardly any customer has more than one; the plan is still the right one.

## After

The same measurement after the optimisations, on the same evening and the same laptop: the same start command,
scenarios, rates and number of runs. New are Redis 8.12.2 in Docker and the indexes of migration V5. `orders` and
`order_line` were vacuumed once (`VACUUM (ANALYZE)`) before the measurement, because reading an index without the
table needs an up-to-date visibility map. That changes no data.

### What changed

- **Line totals in one query.** A list page used to load the lines of every order in a query of its own. Now one
  query counts and sums the lines of all orders of the page.
- **Order detail in two queries.** One joins the order, its lines, their products, categories and sellers; the other
  reads the payments. Joining lines and payments in one query would return every combination of the two.
- **Two indexes.** `(purchased_at, id)` serves the lists without a status filter and `(status, purchased_at, id)` the
  list by status. An index on `(seller_id, order_id)` was tried on a copy of the database and left out: it saved
  about 3 ms of a count that takes 30 ms or more, and it is 9.5 MB large.
- **Deferred join.** A subquery finds the 20 ids of the page in the index, and only these rows are read from the
  table. With the index alone, page 4,000 still read the 80,000 rows it skips: 60 ms instead of 18 ms.
- **Redis cache for order details**, described in [architecture.md](architecture.md#order-detail-cache).

### Latency at the same rates

Median of three round-robin runs. Every scenario served its full rate, no request failed and none was dropped.

| Scenario | Rate/s | p50 before | p50 after | p95 before | p95 after | p99 before | p99 after | p95 change |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| detail-admin (cache on) | 400 | 7.0 | 2.1 | 9.0 | 3.0 | 13.0 | 3.5 | -67 % |
| detail-customer (cache on) | 400 | 7.0 | 2.2 | 10.0 | 3.3 | 19.1 | 3.8 | -67 % |
| list-all | 20 | 80.9 | 22.0 | 96.0 | 26.0 | 107.0 | 31.3 | -73 % |
| list-status | 20 | 53.8 | 11.6 | 64.3 | 13.4 | 73.5 | 14.3 | -79 % |
| list-dates | 20 | 67.5 | 12.7 | 76.1 | 14.5 | 86.8 | 15.3 | -81 % |
| list-customer | 20 | 27.5 | 8.6 | 31.5 | 10.3 | 33.6 | 11.1 | -67 % |
| list-seller | 20 | 58.1 | 36.7 | 67.6 | 44.6 | 76.0 | 58.2 | -34 % |
| list-deep | 10 | 155.6 | 34.0 | 186.5 | 38.8 | 209.5 | 44.7 | -79 % |

All times are in milliseconds. `list-deep` is far below 200 ms, so the API keeps its page numbers; paging by the last
seen order (keyset paging) is not needed.

### Maximum rate

The highest step with p95 < 200 ms, errors < 1 % and at least 98 % of the requests sent. After the optimisation, the
machine is the limit: k6, the application, PostgreSQL, Redis and Keycloak share 4 cores / 8 threads.

| Endpoint | Before | After |
|---|---|---|
| `GET /api/orders?page=0&size=20` | 40/s | at least 220/s on this machine; load generator on the same host |
| `GET /api/orders/{id}`, cache off | 800/s | 600–1,100/s, median 800/s, on this machine; load generator on the same host |
| `GET /api/orders/{id}`, cache on | | at least 3,500/s on this machine; load generator on the same host |

- **List:** two ramps ended at 240/s and 220/s; the table shows the lower one.
- **Detail, cache off:** three ramps with the steps of the baseline (600/s to 1,400/s) ended at 600/s, 800/s and
  1,100/s. The lowest one had a short stall at 800/s and then passed every step up to 1,100/s. When overloaded, the
  application served about 1,100/s, compared with about 880/s before.
- **Detail, cache on:** at 4,000/s p95 was still 42 ms, but k6 could not send the full rate any more. The most it
  sent was 4,300/s.

### The cache, with and without

Both columns "after" contain the query fixes. Without the cache means `spring.cache.type=none`.

| | Before | After, cache off | After, cache on |
|---|---:|---:|---:|
| detail-admin p50 / p95 / p99 | 7.0 / 9.0 / 13.0 ms | 5.1 / 6.3 / 9.0 ms | 2.1 / 3.0 / 3.5 ms |
| detail-customer p50 / p95 / p99 | 7.0 / 10.0 / 19.1 ms | 5.0 / 6.0 / 9.0 ms | 2.2 / 3.3 / 3.8 ms |
| Ramp with steps from 2,000/s to 5,000/s | not run | every step overloaded, 1,120-1,170/s served | within the limits up to 3,500/s |
| SQL statements per request | 3 + products + categories | 2 | 0 for a hit |

The cache halves p95 at the fixed rate, and the machine serves about three times as many requests with it, because a
hit needs neither PostgreSQL nor a database connection.

**These numbers favour the cache.** The scenarios repeat a hot set of 1,000 and 17 orders, so after the warm-up nearly
every request is a hit. Over the whole series Redis counted 284,942 hits and 3,068 misses (98.9 %). The misses are the
first read of each order in each of the three rounds (1,025, 1,021 and 1,022), which happen in the warm-up; the hit
rate of the measured stages was therefore about 100 %. Requests spread over all 99,443 orders would hit far less often,
and a miss costs two trips to Redis on top of the database queries.

**The cache was really off:** before the measurement without cache, Redis was emptied and its statistics were reset.
Ten detail requests, five orders twice, then left `keyspace_hits` and `keyspace_misses` at 0 and `DBSIZE` at 0, and
Redis had received no `GET` or `SET`. After the whole series the three numbers were still 0.

**Responses did not change.** The 50 order details and 6 list pages saved before the optimisation were read again
twice: with an empty cache (50 misses) and once more from Redis (50 hits). Both times all 56 responses were
byte-identical, including statuses, timestamps and amounts such as `145.00`.

### When the cache can be out of date

A status change evicts the cached order after its commit. In two cases an old state can still stay in the cache, for at
most ten minutes, when the entry expires:

1. **A race.** A read misses the cache and loads the old state just before the change commits, but writes it to Redis
   only after the eviction.
2. **A failed eviction.** Redis cannot be reached at the moment of the eviction, but keeps running with its data. (A
   restarted Redis is empty, because nothing is saved to disk.)

We accept this. The race needs a cache miss and a status change of the same order within a few milliseconds, the
expiry limits how long it lasts, and it affects only `GET /api/orders/{id}`: lists and status changes always use the
database, so no decision is made on an old state. Versioned compare-and-set writes would close the race: the cached
value carries the order's version, and a write that is not newer than what Redis already knows is rejected. The
eviction would then have to leave the new version behind instead of deleting the entry. A failed eviction would also
need to be repeated until it succeeds.

### SQL statements per request

| Request | Before | After |
|---|---:|---:|
| Order detail, not cached | 3 + products + categories (8 in the test) | 2 |
| List, full page of 20 | 22 | 3 |
| List of a customer, page not full | 1 + orders (7 in the test) | 2 |
| List of a seller, full page of 20 | 22 | 3 |

`QueryCountIT` pins the new numbers, so an N+1 query that comes back fails the build.

### Query plans

From [perf/explain/after](../perf/explain/after), compared with the baseline:

| Scenario | Page before | Page after | Count before | Count after | Now |
|---|---:|---:|---:|---:|---|
| list-all | 37 ms | 0.5 ms | 20 ms | 21 ms | Page from the index; the count still scans the table |
| list-status | 12 ms | 0.7 ms | 13 ms | 1.1 ms | Both from `ix_orders_status_purchased_at_id` alone |
| list-dates | 19 ms | 0.6 ms | 19 ms | 2.4 ms | Both from `ix_orders_purchased_at_id` alone |
| list-customer | 0.3 ms | 0.6 ms | none | none | Already used an index; the deferred join adds a little |
| list-seller | 33 ms | 7.5 ms | 31 ms | 30 ms | Page walks the newest orders; the count still scans the table |
| list-deep | 151 ms | 20 ms | 27 ms | 22 ms | Skips 80,000 index entries instead of sorting on disk; the count still scans the table |

`EXPLAIN ANALYZE` measures the time of every row, and this overhead makes sequential scans look slower than they are.
The count of `list-all` takes 22 ms with it and 12 ms with `TIMING OFF` (medians of five executions); in the
application it takes 12 ms.

### Generic and custom plans

This is an attempt that did not work and was reverted.

**The problem.** `list-seller` improves least, also because its page query has a worse plan in the application than in
the table above. After five executions on a connection, PostgreSQL may replace the plan for the actual seller by a
generic one for an average seller. It expects 47 order lines, but `seller1` has 2,033, and it takes 13 ms instead of
4 ms. The comment in migration V5 says that the purchase-date index also serves the list of a seller; with generic plans
PostgreSQL does not use it for large sellers.

**The attempt.** With `plan_cache_mode=force_custom_plan` on every connection, PostgreSQL plans each execution for its
actual parameters. A follow-up run (F) on the same night, with the same method, compared it with the main series:

| | Main series | Custom plans (F) |
|---|---:|---:|
| list-seller, page query in the application | 16 ms | 7 ms |
| list-seller, count query in the application | 14 ms | 20 ms |
| list-seller p50 / p95 / p99 | 36.7 / 44.6 / 58.2 ms | 35.3 / 44.0 / 58.1 ms |
| list-status p50 / p95 / p99 | 11.6 / 13.4 / 14.3 ms | 12.1 / 13.9 / 15.3 ms |
| detail-admin, cache off, p50 / p95 / p99 | 5.1 / 6.3 / 9.0 ms | 7.0 / 9.2 / 16.0 ms |
| Detail, cache off, served when overloaded | about 1,100/s | about 780/s |

**Why it was reverted.** It is a net loss. The seller's page query is twice as fast, but the count is slower by almost
as much, so the request hardly changes. Every other query pays for being planned again each time: the order detail
joins five tables, planning it takes about 1.6 ms, and without the cache it is as slow as in the baseline again.

**The root cause is the cost model.** The custom plan of the count knows the number of rows, but still scans all orders.
By default PostgreSQL assumes that reading a random page costs four times as much as reading the next one
(`random_page_cost` 4). Here all data is in memory, where the difference is small, so index lookups look too expensive.
The generic plan expects far too few rows and therefore chooses the faster index lookups by accident. The same count
for `seller1`, run by hand in a read-only session (second execution, `TIMING OFF`):

| Plan of the count | Time | How it reads `orders` |
|---|---:|---|
| Generic | 14.6 ms | Index lookup for each order of the seller |
| Custom | 19.3 ms | Sequential scan |
| Custom, `random_page_cost` 1.1 | 10.7 ms | Index lookup for each order of the seller |

`random_page_cost` is therefore the next lever. This milestone does not change it, because it affects the plan of
every query and would need a complete new measurement.

### Share of the count query

Measured with Hibernate's slow query log at the fixed rates, in a separate run after the series. Logging makes the
requests a little slower than in the table above. The log has a resolution of one millisecond.

| Scenario | Request p50 | Page query | Count query | Share of the count |
|---|---:|---:|---:|---:|
| list-all | 25 ms | 2 ms | 12 ms | about 50 % |
| list-status | 14 ms | 2 ms | up to 2 ms | up to 15 % |
| list-dates | 15 ms | 3 ms | 2 ms | about 15 % |
| list-customer | 10 ms | 2 ms | none | 0 % |
| list-seller | 39 ms | 16 ms | 14 ms | about 35 % |
| list-deep | 37 ms | 15 ms | 12 ms | about 33 % |

An exact count has to visit every matching row, so for the unfiltered list it is now the largest single cost. This
milestone neither caches nor estimates counts.

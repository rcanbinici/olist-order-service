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

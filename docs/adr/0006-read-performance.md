# ADR-0006: Read performance

Date: 2026-12-26 · Status: accepted

## Context

The read endpoints from ADR-0004 worked on the imported data (99,443 orders), but they had never been measured. A
baseline measurement, described in [performance.md](../performance.md), found three problems:

- **N+1 queries.** A list page of 20 orders ran 22 SQL statements, an order detail at least five. Each statement costs
  about 1.5 ms for the trip to the database and back, even when the query itself takes 0.3 ms.
- **Full table scans.** Every list except a customer's scanned all orders twice, once for the page and once for the
  count. Page 4,000 sorted all orders and spilled 20 MB to disk: 151 ms for the page query alone.
- **Low limits.** With p95 below 200 ms the service handled 40 list requests and 800 detail requests per second.

The goal was to remove the measured causes, prove every change with the same measurement, and change no response.

## Decision

1. **Measure first, and the same way before and after.** k6 sends requests at a constant rate (open model), so a slow
   response does not reduce the load. Each run has a 30 s warm-up and 90 s of measurement; every scenario runs three
   times round-robin, and the median is reported. Ramps find the highest rate. Two measurements have no noise at all:
   the number of SQL statements per request, pinned in `QueryCountIT`, and 56 saved responses that must stay
   byte-identical. Query plans come from `EXPLAIN (ANALYZE, BUFFERS)` on the imported database in a read-only session.
   The application runs with the same JVM settings in every measurement; `spring-boot:run` would otherwise limit the
   JIT compiler.

2. **No more N+1 queries.**
   - A list page loads the line count and total of all its orders in one aggregate query.
   - An order detail loads the order with its lines, their products, categories and sellers in one join (an entity
     graph), and its payments in a second query. Lines and payments in one join would return every combination of
     the two.

3. **Two indexes, chosen from the plans** (migration V5): `(purchased_at, id)` for the lists without a status filter
   and `(status, purchased_at, id)` for the list by status, both newest first. An index on `(seller_id, order_id)`
   was tested on a copy of the database and rejected: it saved about 3 ms of a 30 ms count and takes 9.5 MB. Indexes
   are created only by Flyway migrations, never by hand.

4. **A deferred join for every list.** A subquery finds the ids of the page in the index, with offset and limit, and
   only these rows are read from the table. Standard JPA cannot page inside a subquery, so this uses a Hibernate
   extension. With the index alone, page 4,000 still read the 80,000 rows it skips: 60 ms instead of 18 ms.
   Keyset paging (by the last seen order) was not needed: page 4,000 now has a p95 of 39 ms, and keyset paging would
   have changed the API.

5. **Cache order details, not products and sellers.** The plan said "cache product and seller reads". After decision 2
   products and sellers come with the same join as the lines, so caching them would save no statement. The unit that
   is read again and again is the order detail.
   - **Cache-aside** with `@Cacheable` on `OrderDetailReader`. The value is the response record as JSON, kept for ten
     minutes. An unknown order is not cached.
   - **The cache is shared by all callers**, so the check whether this caller may see the order runs after every cache
     read, on a hit as well as on a miss.
   - **Outside the transaction.** The cache interceptor is ordered around the transaction interceptor. A hit then
     needs no database connection, and a status change evicts the order after its commit. Evicting inside the
     transaction would let a concurrent read put the old state back before the commit.
   - **Writes to Redis happen immediately.** Spring Data Redis writes in the background by default; a status change
     could then be answered before its eviction, and a failed eviction would go unnoticed.
   - **Redis is optional.** Commands time out after 250 ms and fail at once while Redis is disconnected; Redis is not
     part of the health check; a failing cache falls back to the database and logs at most one warning per minute.
     `spring.cache.type=none` switches the cache off. In `compose.yaml` Redis keeps nothing on disk and evicts the
     least recently used entries beyond 128 MB.

6. **A small window of stale data is accepted.** A read that misses the cache just before a status change commits can
   write the old state after the eviction; an eviction can fail during a short Redis outage. The entry is then out of
   date until it expires, at most ten minutes. This affects only `GET /api/orders/{id}`: lists and status changes
   always read the database, so no decision is made on an old state. Versioned compare-and-set writes would close
   the window; they were not worth the complexity here.

7. **Generic plans stay allowed.** After five executions on a connection PostgreSQL may switch to a generic plan for an
   average seller, which makes the seller page query 13 ms instead of 4 ms. Forcing custom plans
   (`plan_cache_mode=force_custom_plan`) was measured and reverted: the page query got faster, but the seller count
   got slower, and planning the five-table detail query on every execution made an uncached detail as slow as in the
   baseline (p95 9.2 ms instead of 6.3 ms). The root cause is the cost model, see the consequences.

8. **Counts stay exact.** They are neither cached nor estimated in this milestone.

## Consequences

- **Measured result**, p95 at the same rates, median of three runs:

  | Request | Before | After |
  |---|---:|---:|
  | Order detail, from the cache / without the cache | 9.0 ms | 3.0 / 6.3 ms |
  | List of the newest orders | 96.0 ms | 26.0 ms |
  | List by status / by purchase date | 64.3 / 76.1 ms | 13.4 / 14.5 ms |
  | List of a customer / of a large seller | 31.5 / 67.6 ms | 10.3 / 44.6 ms |
  | Page 4,000 | 186.5 ms | 38.8 ms |

  The highest rate rose from 40/s to at least 220/s for the list, and for the order detail from 800/s to 600–1,100/s
  (median 800/s) without the cache and to at least 3,500/s with it. A full list page needs 3 statements instead of 22,
  an uncached detail 2 instead of five or more, a cache hit none. All 56 saved responses are unchanged, read from the
  database and from Redis. 243 unit and 57 integration tests pass.
- **The query fixes lower the latency; the cache raises the limit.** Without the cache the highest detail rate stayed
  within the spread of the baseline, although each request is faster.
- **The cache numbers are favourable.** The scenarios repeat a hot set of orders, so almost every request was a hit
  (98.9 % over the whole series, about 100 % while measuring). Requests spread over all orders would hit far less
  often, and a miss costs two extra trips to Redis.
- **The laptop is the limit.** k6, the service, PostgreSQL, Redis and Keycloak share four cores, so the maximum rates
  are lower bounds for comparing before and after, not the capacity of a server.
- **The count is now the largest single cost** of the unfiltered list (about half of a request) and a third of the
  seller list and page 4,000. Estimated counts, or no total for deep pages, would be the next step.
- **The seller list improved least** (p95 −34 %). With `random_page_cost` 1.1 instead of the default 4, the custom plan
  of the seller count uses the index and takes 10.7 ms instead of 19.3 ms (14.6 ms with the generic plan). This
  setting changes the plan of every query, so it needs a complete new measurement and is left for later.
- **Smaller points:** the detail query joins the full seller rows although the response needs only their ids; it was
  kept because that is the version that was measured. The comment in V5 says the purchase-date index also serves the
  seller list, which the generic plan does not do for large sellers; applied migrations are not edited, so
  [performance.md](../performance.md#generic-and-custom-plans) records it. Redis in `compose.yaml` has no password and
  listens on localhost only, which is fine for development but not for a shared environment.

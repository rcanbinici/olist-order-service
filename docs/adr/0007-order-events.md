# ADR-0007: Order events

Date: 2026-12-26 · Status: accepted

## Context

Milestone M7 publishes every order change as an event. The consumers come in later projects: a Python/Spark streaming
pipeline and Java fulfillment services, which must be able to work from the events alone. That led to four
requirements:

- **No change without its event, and no event without its change**, even when Kafka is down or the application
  crashes in the middle of a request.
- **Per order, the events in the order of the changes**, with a version that a consumer can check.
- **Safe retries.** ADR-0004 left creates without idempotency, "planned together with the event relay": a client that
  retries a timed-out `POST` could create an order, and an event, twice.
- **Live traffic.** The 99,441 imported orders (ADR-0003) publish nothing, so the stream needs a source that sends
  realistic orders through the API.

## Decision

### Outbox and relay

1. **A transactional outbox.** `OrderService` writes the event into the table `outbox_event` (migration V6) in the same
   transaction as the change. The alternatives lose events or invent them: sending to Kafka inside the request (a dual
   write) can publish an event for a change that is then rolled back, or commit a change whose send failed; a listener
   after the commit loses the event when the process dies in between; Kafka transactions do not include PostgreSQL.
   Change data capture with Debezium would read the write-ahead log instead, but needs Kafka Connect, a connector and
   a replication slot; a polling relay fits the existing stack.

2. **A polling relay with an advisory lock.** Every 500 ms the relay takes `pg_try_advisory_xact_lock` inside a
   transaction, so only one instance publishes; the lock needs the transaction, because outside one it is released at
   once. It reads the oldest unpublished rows by id (100 per run, through a partial index `WHERE published_at IS NULL`),
   sends them and marks the acknowledged rows in id order, stopping at the first failure. A failure is retried in the
   next run.

3. **No high-water mark.** Ids are assigned when a row is inserted, not when its transaction commits: a transaction
   with a lower id can commit after one with a higher id, and "everything after the last published id" would skip it
   for good. The relay therefore reads the unpublished rows.

4. **The order of each order's events.** The Kafka key is the order id, so all events of an order land in one of the
   three partitions of `orders.events`. The relay sends an event only after the previous event of the same order was
   acknowledged. `OrderService` flushes before it builds an event, so `@Version` has already counted the change: the
   event carries the version the order has after it (`orderVersion` 0 for a new order), and the row lock keeps two
   changes of one order apart.

5. **Producer settings.** `acks=all` and the idempotent producer, so Kafka's own retries neither duplicate nor reorder.
   Short timeouts (`max.block.ms` and `request.timeout.ms` 5 s, `delivery.timeout.ms` 10 s, `linger.ms` 5 ms), so a
   Kafka outage costs a run seconds, not minutes; the outbox keeps the events. The application declares the topic and
   checks it again after a failure, so a fresh or recreated Kafka works without manual steps.

6. **At least once.** A crash between the send and the mark sends the batch again. Consumers deduplicate by `eventId`,
   or ignore an event whose `orderVersion` is not higher than the last one they processed for that order. Published
   rows are deleted after seven days, 1,000 at a time; the gauge `orders.outbox.unpublished` is there for the M8
   dashboard. The bulk import loads history and publishes nothing.

### The event contract

7. **Two event types.** `OrderCreated` carries the complete order with lines, payments and totals, so a consumer can
   build the order from the events alone. `OrderStatusChanged` is small: the previous and the new status and the time.
   Every event has the envelope `eventId`, `eventType`, `schemaVersion`, `occurredAt`, `orderId` and `orderVersion`.
   Amounts are decimal strings such as `"145.00"`, so no consumer reads them as floating point; times are UTC.

8. **JSON with JSON Schema 2020-12**, not Avro with a schema registry: no further infrastructure, readable with the
   console consumer, and easy for the Python consumer. A contract test validates every event the service writes
   against its schema. The test switches format assertions on, because 2020-12 treats `format` as an annotation only.

9. **A strict producer and tolerant readers.** The schemas say `additionalProperties: false`, so the producer cannot
   add a field by accident. Consumers must ignore fields they do not know. Within version 1 only optional fields are
   added; any other change gets a new schema and a new `schemaVersion`.

### The Idempotency-Key header

10. **An optional `Idempotency-Key` on `POST /api/orders`**, following draft-ietf-httpapi-idempotency-key-header-09.
    The same request with the same key within 24 hours answers 201 with the same `Location`, the header
    `Idempotent-Replayed: true` and the order; a different request with the same key answers 422
    `idempotency-key-reused`; a request that fails does not use up its key.

11. **The key row is part of the create transaction.** The table `idempotency_key` (migration V7) has the primary key
    `(caller, idempotency_key)`, where the caller is the token's `sub`: keys of different users are independent, and no
    user can read another user's order through a replay. The row is inserted first, with `INSERT ... ON CONFLICT DO
    NOTHING`, and then read; its foreign key to `orders` is deferred to the commit, because the order is inserted after
    it. Two parallel requests meet at the primary key: the second waits for the first transaction and then finds its
    row. This relies on READ COMMITTED, where every statement sees what was committed before it started.

12. **The fingerprint** is the SHA-256 of the parsed and normalised command, written by a `JsonMapper` of its own: the
    fields in the order of the record components, enum constants by name, amounts with two decimals, times in
    microseconds. Formatting and notation do not change it. Its canonical form is part of the contract: a change makes
    retries across that deployment fail with 422 for up to 24 hours, so a test pins a hash that was computed outside
    Java.

13. **A replay returns the order as it is now**, not a stored copy of the first response as Stripe does. That costs
    about 150 bytes per key instead of the whole response and keeps no second copy of personal data; in exchange a
    client must not expect the same body twice, which the README says.

14. **Two deviations from the draft.** The key is a plain value and not a quoted structured-field string, so `"a"` and
    `a` are two keys. A request that arrives while the first one with its key is still running waits for its result
    instead of getting 409. Both are documented in the README and in OpenAPI. An expired key is deleted before the
    insert, so the hourly cleanup only frees space.

15. **Tokens must carry a non-blank `sub`.** It is part of the primary key, so a validator added to Spring Boot's
    issuer, audience and expiry checks rejects a token without one with 401 `invalid_token` for every endpoint.

### The replayer

16. **A separate program in `replayer/`**: its own Maven project, plain Java 25 with `java.net.http`, Jackson 3 and
    Commons CSV, without Spring and with its own CI job. It knows the service only through its HTTP API. It creates new
    orders from the Olist CSV files, with the customer translated from the per-order `customer_id` to the per-person
    `customer_unique_id` that the import uses, and then sends their status changes. The service stamps its own times;
    the replayer keeps the order of the actions and the gaps between them, divided by `--speed`, and `--max-rate` caps
    all requests, retries included.

17. **Olist history as status changes.** Approved, shipped and delivered use the Olist times; Olist has none for
    invoiced and processing, so they happen at the shipping time. Zero gaps were chosen over invented durations, which
    later analyses would take for data. Times never go backwards. A canceled or unavailable order follows the longest
    lifecycle prefix from which that status is allowed: a canceled order with a delivery date stops at shipped, and an
    unavailable order always passes through approved.

18. **One step per order at a time.** An order's next step enters the queue only after the previous one succeeded and
    its journal line was written, so the requests, the commits and the events of an order keep their order while
    different orders run in parallel.

19. **Its own identity.** The confidential Keycloak client `olist-replayer` uses the client credentials grant; its
    service account has the role ADMIN and a fixed id in the realm file. The fixed id keeps the `sub`, and with it the
    idempotency keys, the same after Keycloak is recreated. The secret comes only from `REPLAYER_CLIENT_SECRET` and is
    for local development only.

20. **Restarts.** An append-only JSON Lines journal records every finished step. A create sends the key SHA-256 of
    `runId:olistOrderId`, the same on every retry and resume. A resumed run sends again what the journal does not show
    as done: a repeated create gets the existing order back, and a repeated status change gets 409, after which a GET
    shows whether the order already has the target status. A run can be resumed only until 23 hours after its start:
    every key of the run is newer than its start, so none can have expired; the age of the last journal line would
    not prove that for a create whose answer was lost.

## Consequences

- **Proven.** 316 unit and 82 integration tests in the service, 72 tests in the replayer. Drills on the local stack:
  Kafka down at startup, the application killed while the relay was running, and Kafka recreated lost no event. The
  replayer created 26 orders with one idempotency key each, and every replayed order's versions arrived in Kafka as
  0..n without gaps or repeats. A deleted journal line after a create got the existing order back; repeated status
  changes added no events.
- **ADR-0004 is superseded in part:** creates accept an `Idempotency-Key`. **ADR-0005 is extended:** the realm has a
  confidential client besides its two public ones.
- **Consumers carry part of the work.** They must deduplicate, ignore unknown fields, and expect that imported orders
  have no `OrderCreated`: their first event after a change is an `OrderStatusChanged` with `orderVersion` 1 or higher.
- **Costs.** Every change writes one more row, and an event reaches Kafka up to the relay delay (500 ms) later. One
  relay instance publishes at a time, which bounds the throughput; partitioned relays would be the next step.
- **Accepted limits of the replayer:** a run that takes longer than 23 hours cannot be resumed (the whole history takes
  about eight hours with the default rate cap); Ctrl+C prints no summary; the journal is not forced to disk, so it
  survives the death of the process but not of the computer; its copy of the status transitions would not notice a
  change in the service until a 409.
- **Open for M8:** filter-chain firewall rejections (a malformed URL or `Authorization` header) still give 500 and need
  a `RequestRejectedHandler` bean; Tomcat answers ASCII control characters in headers with an HTML 400, not a problem
  document; the outbox gauge belongs on the dashboard. **Resolved in M8:** the firewall rejections in fact gave 401,
  not 500: Spring Security's default handler forwards them to `/error`, which the filter chain denies. A
  `RequestRejectedHandler` bean now answers them with 400 `malformed-request` on both ports and counts them in
  `http.server.requests`. Tomcat's HTML 400 stays, documented as a known limit in
  [Malformed requests](../architecture.md#malformed-requests). The outbox gauge is on the dashboard.

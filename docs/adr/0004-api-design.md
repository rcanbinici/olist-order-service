# ADR-0004: API design

Date: 2026-12-24 · Status: accepted

## Context

The service needs an HTTP API on top of the domain from ADR-0002 and the data imported in ADR-0003: create an
order, read one, list orders with filters, and move an order through its lifecycle. Security, performance and
events come in later milestones, so the design must leave room for them without building them now.

Olist stores only each order's final status, but its timestamps show which steps an order went through:

| Final status | Orders | What the timestamps show |
|---|---:|---|
| delivered | 96,478 | 96,455 approved, handed to the carrier and delivered |
| shipped | 1,107 | all approved and handed to the carrier |
| canceled | 625 | 141 before approval, 409 after approval, 69 after handing to the carrier, 6 after delivery |
| unavailable | 609 | all approved, none handed to the carrier |
| invoiced / processing | 314 / 301 | approved, not handed to the carrier |

Other facts that shaped the design:

- **There is no price catalog.** Price and freight exist only per order line, and the same product sells at
  different prices from different sellers.
- **Payments match the order value.** In 98,362 of 98,665 orders (99.7%) the payments add up exactly to the sum
  of price and freight.
- **Orders are small.** The largest order has 21 lines; the most payments in one order is 29 (vouchers).

## Decision

**Endpoints**

| Method and path | Purpose |
|---|---|
| `POST /api/orders` | Create an order with its lines and payments: 201 with a `Location` header |
| `GET /api/orders/{id}` | Get one order with lines, payments and totals |
| `GET /api/orders` | List order summaries, filtered by status, customer and purchase time |
| `POST /api/orders/{id}/status-changes` | Move an order to its next status |

1. **The lifecycle is a transition table in `OrderStatus`**, derived from the data above:
   created → approved → invoiced → processing → shipped → delivered; canceled is allowed from every status
   before delivered (69 orders were canceled after handing to the carrier); unavailable from approved,
   invoiced and processing. Delivered, canceled and unavailable are final, and a change to the current status
   is illegal. Whether invoiced comes before processing cannot be seen in the data; this order is an
   assumption. Entering approved, shipped or delivered records the time. `Order.changeStatus` enforces the
   table; imported orders keep their source status and timestamps, even the 6 delivered-then-canceled ones.
   A state-machine library was not used: eight states without hierarchy fit in one `switch`, and a table can
   be tested completely (all 64 pairs).

2. **One endpoint for status changes**, with the target status in the body. One endpoint per action
   (`/approve`, `/ship`, ...) would be more explicit in the API description but needs seven endpoints; a
   `PATCH` of the status field would present a business command as a field edit. A single endpoint also maps
   directly onto the `OrderStatusChanged` event planned for the outbox, and a replayer can send historical
   statuses without code per status.

3. **Creating an order.** The client sends price and freight per line: this service is the system of record
   for orders, and prices are decided upstream by a cart or pricing service. Payments are part of the request
   and must add up to price plus freight, otherwise 422. `not_defined` is rejected for new payments; it exists
   only in imported data. Without a delivery address, the customer's address is copied, as ADR-0002's snapshot
   rule requires. The server sets the id, the status `created` and the purchase time. Unknown customer, product
   or seller ids give one 422 that lists every unknown id.

4. **Offset paging** with page, size and a total count: 20 orders by default, at most 100, sortable only by
   purchase time, always with the id as a second sort key so that orders with the same purchase time keep
   their place between pages. Keyset paging is faster for deep pages but has no total count and no "go to
   page N"; it is reconsidered with measurements in the performance milestone. Pages are serialized in Spring
   Data's stable `PagedModel` format, not as `PageImpl` internals.

5. **Errors are RFC 9457 problem details**, each with a type of the form
   `urn:olist-order-service:problem:<name>`:

   | Status | Meaning | Types |
   |---|---|---|
   | 400 | The request is malformed or invalid | `validation-failed` (with a list of fields), `malformed-request`, `invalid-parameter` |
   | 404 | The order does not exist | `order-not-found` |
   | 409 | The request conflicts with the order's current state | `illegal-status-transition` (with current, requested and allowed statuses), `concurrent-modification` |
   | 422 | The request is well-formed but cannot be carried out | `unknown-reference`, `payment-total-mismatch`, `delivery-address-required` |

   Client mistakes never cause a 500, including unknown enum values, unparseable timestamps, years PostgreSQL
   cannot store and page numbers that overflow the query offset. An unexpected error is logged and answered
   with `internal-error` without details. Since M8 this also holds for requests that Spring Security's
   firewall rejects: they get 400 `malformed-request`. Requests that Tomcat rejects before the application
   runs still get Tomcat's HTML 400; see [Malformed requests](../architecture.md#malformed-requests).

6. **Concurrent updates give 409 through the existing `@Version`.** ETags with `If-Match` were not added:
   they protect free-form edits against lost updates, but this API only has commands that are checked against
   the current status, so a second, conflicting status change is already rejected.

7. **Layers point one way: api → application → domain.** Controllers never see entities; the application
   service maps entities to response records inside its transaction, because open-in-view is off and lazy
   associations cannot load later. Request records with their validation rules stay in the API layer and are
   mapped to plain commands.

8. **Wire format.** Status and payment type are lowercase strings as stored (`shipped`, `credit_card`); numbers
   and Java constant names are rejected. Timestamps are ISO-8601 instants in UTC, written by an injected clock
   that ticks in microseconds, PostgreSQL's precision, so a create response equals a later read. Amounts
   always have two decimals. Validation messages are English whatever the machine's or the client's locale.

9. **API description:** springdoc-openapi 3.3.1 serves the OpenAPI document and Swagger UI; enum values and
   every documented error response are tested so the description cannot drift from the code. Since M8 the
   `prod` profile switches the OpenAPI document and Swagger UI off, and every documented error response has
   an example that the real handler builds.

## Consequences

- **Verified:** 172 unit and 33 integration tests pass, with Turkish and with English JVM locales. On the
  imported data the list reports 1,107 shipped, 609 unavailable and 625 canceled orders; a new order was
  walked through its lifecycle by hand, including the rejected changes.
- **Prices are trusted.** The service checks that payments match the lines, but not that the prices are
  right; that belongs to the system that sets them.
- **Rules apply to new orders only.** 1,349 imported orders do not satisfy the payment rule and some do not
  fit the lifecycle; they are kept as imported, and only their next status change is checked.
- **Not optimised yet.** Listing loads each order's lines separately to compute line count and total (N+1),
  and every page runs a count query. Both are left for the performance milestone, which measures this version
  first.
- **No idempotency for creates.** A client that retries a timed-out `POST` can create the order twice. An
  `Idempotency-Key` header is planned together with the event relay, which needs it. Superseded by
  [ADR-0007](0007-order-events.md): since M7, creates accept an `Idempotency-Key`.
- **No API versioning.** There is one version; Spring Framework 7's built-in versioning can be added when a
  breaking change is needed.
- **Known gaps:** an unparseable `page` or `size` falls back to the defaults (Spring Data's behaviour);
  Swagger UI is enabled in every profile and should be switched off in production; the catch-all handler for
  unexpected errors must not swallow security exceptions once authorisation is added. Since M8, the `prod`
  profile switches Swagger UI and the OpenAPI document off.

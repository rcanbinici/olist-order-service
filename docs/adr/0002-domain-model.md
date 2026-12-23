# ADR-0002: Domain model

Date: 2026-12-23 · Status: accepted

## Context

The service owns orders and their payments for the Olist Brazilian e-commerce dataset: about 99,000 orders
from 2016–2018, spread over nine CSV files. The data is not a clean domain model, and four properties of it
shaped the design:

- **The customer id changes with every order.** Olist's `customer_id` is generated per order; the same
  person ordering twice gets two ids, and only `customer_unique_id` identifies the person. The customer file
  also carries the address used for that order.
- **Order lines and payments have no ids of their own.** A line is identified by the order id plus a running
  number, and each row is one unit (two of the same product are two rows). Payments work the same way: an
  order can be paid in several parts, numbered by `payment_sequential`.
- **Some files are not about processing orders.** Reviews (customer opinion, with duplicate review ids) and
  geolocation (about a million coordinates by zip prefix) are analytics data.
- **Timestamps have no time zone and money has no currency.** Times are Brazilian local time; amounts are
  Brazilian reais.

Later milestones depend on this model: the bulk import (M3), the REST API and status rules (M4),
customer-level security (M5), performance work (M6) and order events (M7).

## Decision

1. **Scope: orders, order lines, payments, customers, products, categories and sellers.** Reviews and
   geolocation stay out. Nothing in the order lifecycle reads them; including them would add tables,
   entities and duplicate-key cleanup with no use in the API. Analytics projects can read them from the raw
   data.

2. **A customer is a real person, keyed by `customer_unique_id`.** Each order keeps Olist's per-order
   `customer_id` as `source_customer_id`, so imported rows can be traced back to the source. The delivery
   address is stored on the order as a snapshot (`Address`, an embedded value object). Mirroring Olist's
   per-order customer would have been simpler to import, but "show a customer their orders" would not work
   for returning customers, and an order must keep showing where it was shipped even after the customer moves.

3. **Order lines and payments use composite primary keys and belong to the Order aggregate.** The keys
   `(order_id, line_number)` and `(order_id, sequence)` come straight from the data and are mapped with
   `@EmbeddedId` and `@MapsId`. `Order` is the aggregate root: lines and payments have no repositories, are
   created only through `Order` methods, and are saved and deleted with the order (cascade and orphan removal).
   A surrogate `bigint` id with a unique constraint was the simpler alternative; the composite key was chosen
   because it states the real identity and keeps children unable to exist without their order.

4. **Associations to customer, product and seller are lazy `@ManyToOne` references.** They allow natural
   navigation such as `line.getProduct()` and match how most Spring Data JPA code is written. Referencing other
   aggregates only by id would keep the boundaries stricter, but would push every join into hand-written
   queries.

Supporting choices:

- Schema changes go only through Flyway, and Hibernate validates the mapping at start-up
  (`ddl-auto=validate`), so column types are `varchar` and `integer` to match the Java `String` and `Integer`
  exactly. Zip code prefixes are text, because they can start with zero.
- Status and payment type are Java enums stored with the lowercase Olist values (`@EnumeratedValue`) and
  protected by `CHECK` constraints.
- `orders.version` enables optimistic locking. It is a `Long` rather than `long`: ids are preassigned, so a
  `null` version is how Spring Data recognises a new order.
- Line numbers are never reused within a loaded order, because Hibernate runs inserts before deletes in a
  flush and a reused number would collide with the row being removed.
- Timestamps are stored as `timestamptz` and mapped to `Instant`; money is `numeric(12,2)` mapped to `BigDecimal`.

## Consequences

- **Easier:** the API can list a customer's orders across purchases, which M5 relies on to restrict
  customers to their own orders. The schema documents itself: constraints, keys and the ER diagram in
  `docs/architecture.md` describe the rules without reading the code.
- **Import (M3):** the import has to merge Olist's per-order customer rows into one customer per person, and
  choose which address becomes the "last known" one. Payment sequences in the source data are not always
  1, 2, 3, so imported payments must keep their original numbers rather than use `Order.addPayment`.
  Saving entities with preassigned ids through JPA runs a `SELECT` before each `INSERT`, so the bulk import
  should write with JDBC batches instead of repository `save` calls.
- **Status changes (M4):** the order version increases only when the order row itself changes. Adding or
  removing just a line or a payment does not, so concurrent changes to children need an explicit version
  increase (for example `OPTIMISTIC_FORCE_INCREMENT`) in the service layer.
- **Performance (M6):** lazy associations load one query at a time. Reading one order with its lines and
  payments already takes several queries, and listing orders will multiply that (the N+1 problem). Two `List`
  collections cannot be join-fetched in one query, so the fix will combine fetch joins, batch fetching and
  query design.
- **Data not modelled:** review scores and coordinates are unavailable to this service. If a later feature
  needs them, they arrive through a new migration and a deliberate scope change.

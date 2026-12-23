# ADR-0003: Import design

Date: 2026-12-23 · Status: accepted

## Context

The service needs the Olist dataset in the schema from ADR-0002: seven CSV files with about 450,000 rows, of which
the service uses orders, customers, order items, payments, products, sellers and the category translation.
Profiling the files before writing any code showed what the import must handle:

- **Customers are per order.** 99,441 customer rows describe 96,096 people; 2,997 of them ordered more than once
  (up to 17 times) and 252 used more than one address.
- **Payment numbers do not always start at 1.** In 80 orders the only payment has sequence 2 or higher.
- **Not every order is complete.** 775 orders have no items and one has no payments.
- **Categories are incomplete.** 610 products have no category, and two categories used by products are missing
  from the translation file.
- **File details.** The translation file starts with a UTF-8 byte order mark; fields are sometimes quoted and
  sometimes not; timestamps are local Brazilian time without a zone, in years when Brazil still used daylight
  saving time.
- **Data-quality issues.** 166 orders were handed to the carrier before they were purchased, 23 were delivered
  before the carrier received them, and 8 are marked delivered without a delivery date. Seller city names are
  inconsistent text.

The import also has to be repeatable and should not slow down or complicate the web application.

## Decision

1. **Extract, load, then transform (ELT) through staging tables.** A Spring Batch job loads each CSV file unchanged
   into a text-only table in a separate `staging` schema, validating every row on the way. One SQL step then fills
   the domain tables with `INSERT ... SELECT`. Merging customers is a single `DISTINCT ON` query that keeps each
   person's address from their most recent order, and time-zone conversion is `AT TIME ZONE 'America/Sao_Paulo'`,
   which applies the daylight-saving rules of each date. The alternative, Java processors per domain table with
   in-memory lookups, would have hidden set-based logic in loops and been slower.

2. **Idempotent runs.** Each run empties the staging tables first, and every domain insert uses
   `ON CONFLICT DO NOTHING`. Running the job again changes nothing, and a failed run can simply be started again.
   Refusing a second run or deleting all data first were the alternatives; neither allows a safe retry.

3. **A separate run mode.** The job exists only in the `import` Spring profile, which starts without a web server,
   runs the job, writes a report and exits. A failed job ends with a non-zero exit code, so scripts and schedulers
   can detect it. The web application never imports on start-up, because a batch run and a service have
   different lifecycles.

4. **Spring Batch's tables are a Flyway migration.** V3 contains Spring Batch's official PostgreSQL schema for the
   exact version in use, and Spring Boot's own schema initialisation is switched off, so ADR-0001's rule that the
   schema changes only through Flyway still holds.

Supporting choices:

- Writes use JDBC batches, not JPA `save()`, which would run a `SELECT` before every insert of a preassigned id.
- Invalid rows (wrong id format, unknown status, unparseable number or timestamp) are skipped up to a configurable
  limit and written with their line number and reason to `data/import-rejects.csv`; database errors are never
  skipped and fail the job. Values are validated against the domain column types, so the transform cannot fail
  on a value that reached staging.
- Rows whose parent was rejected, such as the items of a skipped order, are left out by joins instead of breaking
  a foreign key, and are counted in the report.
- Staging tables are `UNLOGGED`: faster to write, not crash-safe, acceptable because every run refills them.
- Data-quality issues are imported unchanged and only counted. Cleaning belongs to analytics, not to the
  system of record.

## Consequences

- **Verified result:** the full dataset imports in about 57 seconds with exact counts (99,441 orders, 96,096
  customers, 112,650 order lines, 103,886 payments) and no rejected or lost rows. A second run inserts nothing.
- **Inserts only:** if the source files change, a rerun adds new rows but does not update existing ones. Updating
  would need `ON CONFLICT DO UPDATE` and a rule for which version wins; that is not needed for a one-time
  historical import.
- **No resume:** a failed run starts again from empty staging tables rather than continuing where it stopped.
  With a run time of about a minute, this is simpler than restartable readers.
- **Two copies during an import:** the staging schema holds a raw copy of the files next to the domain tables
  until the next run empties it.
- **Performance work left open:** the load steps write about 10,000 to 19,000 rows per second and the transform
  takes about 24 seconds. Batched multi-row inserts in the JDBC driver and table statistics after loading
  (`ANALYZE`) are the next things to measure.

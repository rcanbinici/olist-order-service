# olist-order-service

Production-style Spring Boot 4 service for orders and payments on ~100k real e-commerce orders,
publishing every change to Kafka through a transactional outbox.

> Work in progress — see [docs/PLAN.md](docs/PLAN.md).

## Architecture
Database schema (ER diagram), the Order aggregate and the import flow are described in
[docs/architecture.md](docs/architecture.md).

## Results

### Bulk import (M3)

The full Olist dataset imports with exact row counts, no rejected rows and no rows lost between files:

| Table | Rows |
|---|---:|
| orders | 99,441 |
| customers (real people, merged from 99,441 per-order records) | 96,096 |
| order lines | 112,650 |
| payments | 103,886 |
| products | 32,951 |
| sellers | 3,095 |
| categories | 73 |

Duration per step, first run on an empty database:

| Step | Rows | Seconds | Rows per second |
|---|---:|---:|---:|
| Load orders | 99,441 | 9.99 | ~10,000 |
| Load customers | 99,441 | 6.28 | ~15,800 |
| Load order items | 112,650 | 8.17 | ~13,800 |
| Load payments | 103,886 | 5.48 | ~19,000 |
| Load products | 32,951 | 2.63 | ~12,500 |
| Load sellers and translations | 3,166 | 0.21 | |
| Transform into the domain tables | 448,192 | 23.91 | ~18,700 |
| **Total** | | **~57** | |

A second run inserts no rows and leaves every table unchanged; its transform step takes 5.9 s instead of 23.9 s,
because it only checks keys. The data-quality issues found in the source are imported unchanged and reported:
166 orders handed to the carrier before purchase, 23 delivered before the carrier received them, and 8 marked
delivered without a delivery date.

Measured on a Windows laptop (16 GB RAM) with PostgreSQL 17 in Docker Desktop, Java 25 and a chunk size of 1,000.
Load-test results (M6) and dashboards (M8) follow later.

## Quickstart
Requires Java 25 and Docker.

```bash
cp .env.example .env   # then set your own database credentials
docker compose up -d
./mvnw spring-boot:run
curl http://localhost:8080/actuator/health
```

Run all tests (Docker must be running): `./mvnw verify`

## Design decisions
- [ADR-0001: Technology stack](docs/adr/0001-tech-stack.md)
- [ADR-0002: Domain model](docs/adr/0002-domain-model.md)
- [ADR-0003: Import design](docs/adr/0003-import-design.md)

## Data
[Olist Brazilian E-Commerce Public Dataset](https://www.kaggle.com/datasets/olistbr/brazilian-ecommerce),
licensed CC BY-NC-SA 4.0. Not stored in this repository.

1. Download the dataset from Kaggle (a free account is needed) and unzip it into `data/olist`, which Git ignores.
   The reviews and geolocation files are not used.
2. Start the database and run the import:

```bash
docker compose up -d
./mvnw spring-boot:run -Dspring-boot.run.profiles=import
```

The application imports the files, prints a report and exits; the exit code is not zero if the import failed.
The report is also written to `data/import-report.md`, and skipped rows to `data/import-rejects.csv`.
Running the import again does not duplicate or change existing data.

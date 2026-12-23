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

## API
Swagger UI runs at <http://localhost:8080/swagger-ui.html>; the OpenAPI document is at `/v3/api-docs`.

| Method and path | Purpose | Success | Errors |
|---|---|---|---|
| `POST /api/orders` | Create an order with its lines and payments | 201 | 400, 422 |
| `GET /api/orders/{id}` | Get one order | 200 | 400, 404 |
| `GET /api/orders` | List orders by status, customer and purchase time | 200 | 400 |
| `POST /api/orders/{id}/status-changes` | Move an order to its [next status](docs/architecture.md#order-lifecycle) | 200 | 400, 404, 409 |

Errors are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem details (`application/problem+json`).
The examples use ids from the Olist dataset, so import it first (see [Data](#data)).

Create an order. The payments must add up to price plus freight of all lines; without a `deliveryAddress`, the
customer's address is copied:

```bash
curl -i http://localhost:8080/api/orders \
  -H 'Content-Type: application/json' \
  -d '{
    "customerId": "ff22e30958c13ffe219db7d711e8f564",
    "lines": [{
      "productId": "b98992ea80b467987a7fbb88e7f2076a",
      "sellerId": "25be943a321c8938947bdaabca979a90",
      "price": 145.00,
      "freightValue": 21.46
    }],
    "payments": [{"type": "credit_card", "installments": 3, "amount": 166.46}]
  }'
```

Get an order:

```bash
curl http://localhost:8080/api/orders/54282e97f61c23b78330c15b154c867d
```

List the orders that were purchased in August 2018 and are still marked shipped, oldest first. All filters are
optional; `purchasedFrom` is inclusive and `purchasedTo` exclusive. A page has 20 orders by default and at most 100:

```bash
curl 'http://localhost:8080/api/orders?status=shipped&purchasedFrom=2018-08-01T00:00:00Z&purchasedTo=2018-09-01T00:00:00Z&sort=purchasedAt,asc&page=0&size=10'
```

Change the status of the order created above; its id is in the `Location` header of that response:

```bash
curl http://localhost:8080/api/orders/<id>/status-changes \
  -H 'Content-Type: application/json' \
  -d '{"status": "approved"}'
```

## Design decisions
- [ADR-0001: Technology stack](docs/adr/0001-tech-stack.md)
- [ADR-0002: Domain model](docs/adr/0002-domain-model.md)
- [ADR-0003: Import design](docs/adr/0003-import-design.md)
- [ADR-0004: API design](docs/adr/0004-api-design.md)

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

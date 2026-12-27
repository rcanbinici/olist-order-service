# olist-order-service

[![CI](https://github.com/rcanbinici/olist-order-service/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/rcanbinici/olist-order-service/actions/workflows/ci.yml)
[![Codecov](https://codecov.io/gh/rcanbinici/olist-order-service/branch/main/graph/badge.svg)](https://codecov.io/gh/rcanbinici/olist-order-service)

Production-style Spring Boot 4 service for orders and payments on ~100k real e-commerce orders,
publishing every change to Kafka through a transactional outbox.

## Highlights
- **Import:** 99,441 orders, 448,192 rows in all tables, in about 57 seconds, with exact row counts and no rejected rows
  ([bulk import](#bulk-import-m3)).
- **Reads:** p95 of the newest orders from 96 ms to 26 ms, with 3 SQL statements instead of 22; order details from the
  cache in 3 ms, before 9 ms ([read performance](#read-performance-m6)).
- **Events:** Kafka stopped for 62 seconds during a replay; up to 192 events waited in the outbox, and all 584 were
  published ([operations](#operations-m8)).
- **Tests:** 334 unit and 112 integration tests in the service, 72 tests in the replayer
  ([quickstart](#quickstart)).
- **Image:** amd64 and arm64; CI fails on a critical vulnerability that has a fix ([container image](#container-image)).

## Architecture
```mermaid
flowchart LR
    clients["API clients<br/>(Swagger UI, curl)"]
    replayer["Replayer<br/>(Olist history)"]
    keycloak["Keycloak"]
    subgraph service ["Order service"]
        api["REST API<br/>port 8080"]
        application["Application"]
        domain["Domain"]
        relay["Outbox relay"]
        management["Health and metrics<br/>port 8081"]
        api --> application --> domain
    end
    postgres[("PostgreSQL<br/>orders, outbox,<br/>idempotency keys")]
    redis[("Redis<br/>order detail cache")]
    kafka[["Kafka topic<br/>orders.events"]]
    consumers["Later consumers"]
    prometheus["Prometheus"]
    grafana["Grafana"]

    clients -- "requests with a token" --> api
    replayer -- "requests with a token" --> api
    clients -. "get a token" .-> keycloak
    replayer -. "get a token" .-> keycloak
    api -. "get the signing keys" .-> keycloak
    application -- "orders and events,<br/>one transaction" --> postgres
    application -- "cache order details" --> redis
    relay -- "read unpublished events" --> postgres
    relay -- "publish" --> kafka
    kafka -.-> consumers
    prometheus -- "scrape" --> management
    grafana -- "query" --> prometheus
    style consumers stroke-dasharray: 5 5
```

Database schema (ER diagram), the Order aggregate, the import flow, the cache, the outbox and the security rules are
described in [docs/architecture.md](docs/architecture.md).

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

### Read performance (M6)

Load tests with k6 on the imported data, before and after removing N+1 queries, adding two indexes and caching order
details in Redis. Both at the same fixed request rate, median of three runs:

| Request | Rate/s | p95 before | p95 after | SQL statements |
|---|---:|---:|---:|---|
| Order detail, from the cache | 400 | 9.0 ms | 3.0 ms | 5 or more → 0 |
| Order detail, cache off | 400 | 9.0 ms | 6.3 ms | 5 or more → 2 |
| List, newest orders | 20 | 96 ms | 26 ms | 22 → 3 |
| List by status | 20 | 64 ms | 13 ms | 22 → 3 |
| List by purchase date | 20 | 76 ms | 15 ms | 22 → 3 |
| List of a customer (17 orders) | 20 | 32 ms | 10 ms | 18 → 2 |
| List of a large seller | 20 | 68 ms | 45 ms | 22 → 3 |
| List, page 4,000 | 10 | 187 ms | 39 ms | 22 → 3 |

The highest rate with p95 below 200 ms rose from 40/s to at least 220/s for the list. For order details it was 800/s
before; now it is 600–1,100/s, median 800/s, without the cache and at least 3,500/s with it. The load generator ran on
the same laptop. Method, query plans and limits are in [docs/performance.md](docs/performance.md); the scripts are in
[perf/](perf/README.md).

### Events (M7)

Drills on the local stack, described in [ADR-0007](docs/adr/0007-order-events.md):

- **No event was lost** when Kafka was down at the start of the application, when the application was killed while the
  relay was running, and when Kafka was recreated.
- **The order was kept.** The events of every replayed order arrived in Kafka with the versions 0..n, without gaps or
  repeats.
- **No order was created twice.** A create that was repeated with its idempotency key returned the existing order.

### Operations (M8)

A [replay](#replayer) of 100 orders against the service in its container, at 2.5 requests per second. Kafka was stopped
after one minute, for 62 seconds:

![Grafana: orders are accepted while unpublished events rise and then drain](docs/images/grafana-replay.png)

*The replay in Grafana: orders are still accepted while Kafka is down, the unpublished events rise, and they drain when
it is back.*

| Measurement | Result |
|---|---|
| Orders created, status changes | 99 (one more has no items and was skipped), 485 |
| Events published | 584 of 584, for every order with the versions 0..n |
| Most unpublished events | 192; 2 were left 14 seconds after the command that started Kafka again |
| Highest memory use of the container | 476 MiB of 768 MiB, in 94 samples of `docker stats` over four minutes |
| `docker compose stop app`, without load | 1.3 to 2.2 seconds, three runs |
| Exit code when the heap runs out | 3, tried with a heap of 24 MB; the restart policy in Compose starts the container again |
| Image layers, unpacked (`docker history`) | application 238 kB, dependencies 103 MB, everything 461 MB |

The image runs as a user without root rights. CI builds it for amd64 and arm64 and fails on a critical vulnerability
that has a fix. Requests that Spring Security's firewall rejects, for example because of `//` in the path, used to get a
misleading 401 and now get a 400 with problem details. The reasons are in [ADR-0008](docs/adr/0008-operations.md).

## Quickstart
Requires Java 25 and Docker. The commands in this README are for Bash; on Windows, use Git Bash.

```bash
cp .env.example .env   # then set your own credentials
docker compose up -d
./mvnw spring-boot:run
```

The application keeps running in this terminal; Ctrl+C stops it. When it has started, this answers `{"status":"UP"}` in
a second terminal:

```bash
curl http://localhost:8080/readyz
```

The database is empty at first. The examples below need the Olist orders; [Data](#data) describes the import.

Or run the service as a container too, which needs only Docker:

```bash
docker compose --profile app up -d --build
```

Port 8080 is taken by either the application on the host or the container, not both: stop one before starting the other,
the container with `docker compose stop app`. See [Container image](#container-image).

Run all tests (Docker must be running): `./mvnw verify`. These are 334 unit and 112 integration tests; the
[replayer](#replayer) has 72 tests of its own.

## Security
`docker compose up -d` starts PostgreSQL, Redis, Kafka, the [monitoring](#monitoring) and a Keycloak at
<http://localhost:8180>, which imports the realm `olist` from [keycloak/olist-realm.json](keycloak/olist-realm.json).
The API accepts only access tokens of that realm. Which orders a user may see and change depends on their role; the
rules are in [docs/architecture.md](docs/architecture.md#security).

The realm also has the client `olist-replayer` for the [replayer](#replayer), with the role ADMIN and the secret
`olist-replayer-dev-only`, **for local development only** as well.

The realm has four demo users. **Their passwords are for local development only:**

| User | Password (dev only) | Role | Acts as |
|---|---|---|---|
| `customer1` | `customer1-dev-only` | CUSTOMER | customer `8d50f5eadf50201ccdcedfb9e2ac8455`, the one with the most orders (17) |
| `customer2` | `customer2-dev-only` | CUSTOMER | customer `ff22e30958c13ffe219db7d711e8f564` |
| `seller1` | `seller1-dev-only` | SELLER | seller `6560211a19b47992c3666cc44a7e94c0` |
| `admin1` | `admin1-dev-only` | ADMIN | |

**With curl:** the client `olist-dev-cli`, also for development only, exchanges a name and password for a token. A
token is valid for five minutes, so the examples below get a new one each time through this Bash function:

```bash
token() {
  curl -s http://localhost:8180/realms/olist/protocol/openid-connect/token \
    -d grant_type=password -d client_id=olist-dev-cli \
    -d "username=$1" -d "password=$1-dev-only" |
    sed -E 's/.*"access_token":"([^"]+)".*/\1/'
}

curl -H "Authorization: Bearer $(token customer2)" http://localhost:8080/api/orders
```

**With Swagger UI:** open <http://localhost:8080/swagger-ui.html>, click **Authorize**, leave `client_id` as it is and
`client_secret` empty, click **Authorize** again and log in as a demo user. Keycloak keeps you logged in, so use a
private window to switch users.

Keycloak imports the realm only when it does not exist yet. After changing the realm file, recreate the container with
`docker compose up -d --force-recreate keycloak`. Its admin console is at <http://localhost:8180/admin>, with the
credentials from `.env`.

## API
Swagger UI runs at <http://localhost:8080/swagger-ui.html>; the OpenAPI document is at `/v3/api-docs`. Both are for
development: with the profile `prod` they do not exist and answer 404. To start with it on the host:

```bash
SPRING_PROFILES_ACTIVE=prod ./mvnw spring-boot:run
```

The Compose service `app` is part of the development stack and keeps the default profile.

| Method and path | Purpose | Success | Errors |
|---|---|---|---|
| `POST /api/orders` | Create an order with its lines and payments | 201 | 400, 401, 403, 422 |
| `GET /api/orders/{id}` | Get one order | 200 | 400, 401, 403, 404 |
| `GET /api/orders` | List orders by status, customer and purchase time | 200 | 400, 401, 403 |
| `POST /api/orders/{id}/status-changes` | Move an order to its [next status](docs/architecture.md#order-lifecycle) | 200 | 400, 401, 403, 404, 409 |

Errors are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem details (`application/problem+json`), except for
some malformed requests that Tomcat itself answers with a [plain HTML 400](docs/architecture.md#malformed-requests).
The examples use ids from the Olist dataset, so import it first (see [Data](#data)), and the `token` function from
[Security](#security).

Create an order. The payments must add up to price plus freight of all lines; without a `deliveryAddress`, the
customer's address is copied:

```bash
curl -i http://localhost:8080/api/orders \
  -H "Authorization: Bearer $(token customer2)" \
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

If the response gets lost, for example in a timeout, the client cannot know whether the order exists. With the optional
header `Idempotency-Key` it can repeat the request safely. The key is any value of 1 to 255 printable ASCII characters
without spaces, such as a UUID, and belongs to the user who sends it. For 24 hours, the same request with the same key
creates no second order: the answer is again 201 with the same `Location`, plus the header `Idempotent-Replayed: true`,
and the body is the order as it is now, not a copy of the first response. A different request with the same key is
answered with 422, and a request that fails does not use up its key. This follows the
[IETF draft](https://datatracker.ietf.org/doc/draft-ietf-httpapi-idempotency-key-header/) with two differences: the key
is a plain value and not a quoted string, so quotes would be part of the key; and a request that arrives while the first
one is still running waits for its result instead of being answered with 409. Run this twice in the same shell; after
`unset KEY`, it creates a new order:

```bash
KEY=${KEY:-$(openssl rand -hex 16)}
curl -i http://localhost:8080/api/orders \
  -H "Authorization: Bearer $(token customer2)" \
  -H "Idempotency-Key: $KEY" \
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

Get an order. An order the caller may not see is answered with 404, as if it did not exist:

```bash
curl http://localhost:8080/api/orders/54282e97f61c23b78330c15b154c867d \
  -H "Authorization: Bearer $(token customer2)"
```

List the orders that were purchased in August 2018 and are still marked shipped, oldest first. The list contains
only orders the caller may see, which for an admin is all of them. All filters are optional; `purchasedFrom` is
inclusive and `purchasedTo` exclusive. A page has 20 orders by default and at most 100:

```bash
curl -H "Authorization: Bearer $(token admin1)" \
  'http://localhost:8080/api/orders?status=shipped&purchasedFrom=2018-08-01T00:00:00Z&purchasedTo=2018-09-01T00:00:00Z&sort=purchasedAt,asc&page=0&size=10'
```

Approve the order created above, which only an admin may do; its id is in the `Location` header of that response:

```bash
curl http://localhost:8080/api/orders/<id>/status-changes \
  -H "Authorization: Bearer $(token admin1)" \
  -H 'Content-Type: application/json' \
  -d '{"status": "approved"}'
```

## Events
Every order that is created or changed through the API is published to the Kafka topic `orders.events`. The event is
stored in the same transaction as the change and sent shortly after it, so the API also works while Kafka is down; see
[docs/architecture.md](docs/architecture.md#events-and-the-outbox).

| Event type | When | Data | Schema |
|---|---|---|---|
| `OrderCreated` | A new order, always `orderVersion` 0 | The complete order with lines, payments and totals | [order-created.v1](src/main/resources/events/order-created.v1.schema.json) |
| `OrderStatusChanged` | A status change, `orderVersion` 1 or higher | Previous status, new status and time | [order-status-changed.v1](src/main/resources/events/order-status-changed.v1.schema.json) |

The message key is the order id, so all events of one order are in the same partition. The value is JSON with the
envelope `eventId`, `eventType`, `schemaVersion`, `occurredAt`, `orderId`, `orderVersion` and the `data` of the event
type; `eventId` and `eventType` are also message headers. Amounts are strings such as `"145.00"`, and times are UTC.

What a consumer must handle:

- **Repeated events.** Delivery is at least once. If the application crashes after sending a batch and before marking it
  as published, the whole batch is sent again. A repeated older event can therefore arrive after a newer one, for example
  with the versions 0, 1, 0, 1. Either remember each processed `eventId` and skip events that were already processed, or
  ignore an event whose `orderVersion` is not higher than the last one processed for that order.
- **Unknown orders.** The orders imported from the Olist data have no `OrderCreated` event, because the import loads
  history and publishes nothing. When such an order changes later, its first event is an `OrderStatusChanged` with
  `orderVersion` 1 or higher. A consumer that needs only new orders can ignore it; one that needs the whole order can get
  it with `GET /api/orders/{id}`.
- **Unknown fields.** Within a schema version, new optional fields can be added. Ignore fields you do not know instead
  of rejecting the event; a breaking change gets a new `schemaVersion`.

Watch the topic with the console consumer in the Kafka container (stop it with Ctrl+C):

```bash
docker compose exec kafka sh -c 'exec /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic orders.events --from-beginning \
  --formatter-property print.key=true --formatter-property print.headers=true'
```

The application creates the topic when it starts. Settings are under `orders.outbox` in
[application.yaml](src/main/resources/application.yaml); published events are deleted from the database after seven days.

## Replayer
The replayer in [replayer/](replayer) is a separate command line program that turns the Olist history into live
traffic. It reads historical orders from the CSV files and sends them through the API as new orders, with the same
customer, products, sellers, prices and payments, followed by their status changes. The service gives the new orders its
own times; what stays from history is the order of the actions and the gaps between them, divided by the speed. Every
action produces an [event](#events), and the events of one order arrive in lifecycle order.

It needs the running Compose stack, the running application and the [imported data](#data):

```bash
./mvnw -f replayer/pom.xml verify
export REPLAYER_CLIENT_SECRET=olist-replayer-dev-only
java -jar replayer/target/olist-replayer.jar --from 2017-05-01 --limit 20
```

If Keycloak was started before the realm had this client, recreate it as described under [Security](#security).

| Option | Default | Meaning |
|---|---|---|
| `--from`, `--to` | no limit | Purchase days to replay; `--to` is exclusive |
| `--limit` | 500 | Number of orders, earliest purchases first, including those that are skipped |
| `--speed` | 86400 | Seconds of history per real second; the default is one day per second |
| `--max-rate` | 20 | Most requests per second. If this holds the replay back, it falls behind and catches up later |
| `--workers` | 4 | Orders that are processed at the same time |

`--help` lists all options. Every ten seconds a line shows the history time reached, the counts and the lag; a summary
follows at the end. Orders that the API cannot accept are skipped and counted with the reason, for example orders without
items or with payments that do not match their total.

**Resuming.** The program writes every finished step to a journal in `replayer-state/`. If it stops, for example with
Ctrl+C or because the service is down for more than a minute, continue the run with the id it printed at the start:

```bash
java -jar replayer/target/olist-replayer.jar --resume <run id>
```

No order is created twice, because every create has an `Idempotency-Key` that is the same in the resumed run. The
service forgets these keys after 24 hours, so a run cannot be resumed more than 23 hours after its start.

To watch the replay, start the console consumer from [Events](#events) in a second terminal, without `--from-beginning`
to see only new events.

## Container image
CI publishes the service as `ghcr.io/rcanbinici/olist-order-service` for amd64 and arm64, with the tags `latest` and the
full commit SHA. To use that image instead of building one:

```bash
docker compose pull app
docker compose --profile app up -d
```

The pull works once the GHCR package is public. Until then, or without a login, build the image locally with
`docker compose --profile app up -d --build`.

- **Content.** A Java 25 runtime (Eclipse Temurin) on Ubuntu 26.04 and the application, without Maven, JDK or sources.
  The [Dockerfile](Dockerfile) builds the jar in a first stage and copies only the result.
- **Layers.** The jar is unpacked into dependencies, Spring Boot loader, snapshot dependencies and application, in this
  order. A code change rebuilds and transfers only the last layer, which is small.
- **User.** The process runs as UID 10001 without a login shell. The files belong to root, so it cannot change them.
- **Memory.** The heap may use 75% of the memory limit of the container, which is 768 MB in `compose.yaml`. More JVM
  options can be passed in the environment variable `JAVA_TOOL_OPTIONS`. If the memory still runs out, the JVM exits
  instead of running on with dead threads, and Compose restarts the container.
- **Health check.** Docker asks `/livez`, which does not depend on the database: a restart would not repair that.
- **Shutdown.** `docker stop` lets running requests finish. Compose waits 40 seconds before it kills the process, longer
  than the 30 seconds that Spring Boot allows them.

Two jobs in [ci.yml](.github/workflows/ci.yml) run after the tests. `image-scan` builds the amd64 image and scans it with
[Trivy](https://trivy.dev); a critical vulnerability that already has a fix fails the job. On `main`, `image-push` then
builds both architectures and pushes them. Only this second job may write packages. The arm64 image contains the same jar
but is not scanned itself. [Dependabot](.github/dependabot.yml) proposes updates every week, which also keeps the pinned
actions and the digests of the base images current.

In the Compose network the container reaches Kafka at `kafka:29092`, a second listener next to `localhost:9092` for the
host, and gets Keycloak's signing keys from `keycloak:8080`. Tokens still come from <http://localhost:8180>, so all
examples in this README work the same way.

## Monitoring
Prometheus collects the metrics of the application, and Grafana shows them in the dashboard "Olist order service":

```bash
docker compose up -d --wait prometheus grafana
```

Open <http://localhost:3000/d/olist-order-service> and log in with `GRAFANA_ADMIN_USERNAME` and `GRAFANA_ADMIN_PASSWORD`
from `.env`. The dashboard is a file in [monitoring/grafana/dashboards](monitoring/grafana/dashboards), so changes made in
the browser are not kept. With Docker Desktop on Windows, Grafana does not notice when the file changes, so run
`docker compose restart grafana` after editing it or switching branches.

Prometheus has two jobs, `olist-order-service-host` for the application on the host and `olist-order-service-compose` for
the container. Only one of them can run, so the other is always `DOWN`, in the first panel of the dashboard and at
<http://localhost:9090/targets>. If both are `DOWN`, the application is stopped.

**Ports.** Health details and metrics are on a management port of their own, 8081. They need no token, so Prometheus
scrapes without credentials. The port is therefore meant to stay internal while the API is public, and by default it
accepts only connections from the same machine. The main port has only the probes `/livez` (is the process alive?) and
`/readyz` (can it serve requests, including its database?), which say nothing but `UP` or `DOWN`. Redis and Kafka are
not part of `/readyz`, because the service works without them.

| Address | Content |
|---|---|
| <http://localhost:8080/livez>, <http://localhost:8080/readyz> | Probes, without details |
| <http://localhost:8081/actuator/health> | Health with details |
| <http://localhost:8081/actuator/prometheus> | All metrics |

The container does not publish port 8081, so there the last two addresses work only inside the Compose network.

`MANAGEMENT_PORT` and `MANAGEMENT_ADDRESS` change the port and the address. With Docker Desktop, Prometheus reaches the
application on the host although it listens only on 127.0.0.1. With Docker on Linux it does not: start the application
with `MANAGEMENT_ADDRESS=0.0.0.0` there, and keep the port closed to other machines.

**During a [replay](#replayer)** these panels matter most:

- *Create requests* and *status changes per minute* show the traffic of the replayer; *replayed* rises only when it
  repeats a request, for example after `--resume`.
- *Unpublished events* and *Age of the oldest unpublished event* should stay near 0. If both keep growing, the relay does
  not keep up or Kafka is down; *Published and failed per minute* tells which. Try it with `docker compose stop kafka`:
  orders are still accepted, and after `docker compose start kafka` both values fall back to 0.
- *Latency* and *Database connections* show when the service itself reaches its limit: waiting connections appear before
  errors do.

## Design decisions
- [ADR-0001: Technology stack](docs/adr/0001-tech-stack.md)
- [ADR-0002: Domain model](docs/adr/0002-domain-model.md)
- [ADR-0003: Import design](docs/adr/0003-import-design.md)
- [ADR-0004: API design](docs/adr/0004-api-design.md)
- [ADR-0005: Security](docs/adr/0005-security.md)
- [ADR-0006: Read performance](docs/adr/0006-read-performance.md)
- [ADR-0007: Order events](docs/adr/0007-order-events.md)
- [ADR-0008: Operations](docs/adr/0008-operations.md)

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
Running the import again does not duplicate or change existing data. This also holds when an import was interrupted, for
example with Ctrl+C: start it again, and it completes with the same row counts.

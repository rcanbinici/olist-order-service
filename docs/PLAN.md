# Plan — olist-order-service

Status: [ ] not started · [~] in progress · [x] done. MVP = M1–M4, M6, M7.
Target: M1–M3 before 2 January; M4–M8 between 18 January and 14 February.

## M1 — Setup: runnable skeleton and CI
- [x] Compose file with PostgreSQL 17; the app starts against it
- [x] Actuator health is UP; a Testcontainers smoke test proves it
- [x] Unit tests (Surefire) and integration tests (Failsafe) split; JaCoCo report
- [x] GitHub Actions runs `./mvnw verify` on every push and pull request
- [x] `.gitattributes`, `.gitignore`, `.editorconfig`, `.env.example`
- Done when: fresh clone → `docker compose up -d` → `./mvnw verify` is green, and CI is green.

## M2 — Domain and persistence
- [x] Flyway migrations for customer, seller, product, order, order_line, payment (Olist columns, proper types, FKs, indexes on FKs)
- [x] JPA entities and repositories in feature packages
- [x] Repository integration tests on PostgreSQL (Testcontainers)
- [x] ADR-0002: how Olist's tables map to the domain (what was kept, renamed or dropped)
- [x] docs/architecture.md started: ER diagram of the schema in Mermaid
- Done when: migrations apply on an empty database and `ddl-auto=validate` passes.

## M3 — Bulk import with Spring Batch
- [x] Manual Kaggle download, documented in README from Kaggle into `data/` (git-ignored)
- [x] Spring Batch job: staging load per file (chunk-oriented), then one SQL transform
- [x] Skip policy for bad rows, written to a reject log with the reason
- [x] Import report: rows read, written, skipped, seconds per step
- Done when: all ~100k orders and related rows load on a clean database; the numbers go into the README.

## M4 — REST API
- [x] Create order, get order, list orders (paging, filter by status, customer, date range)
- [x] Order status as a state machine; illegal transitions return 409
- [x] Bean Validation on requests; RFC 9457 errors
- [x] OpenAPI UI (springdoc 3.x); controller tests
- Done when: every endpoint has a test and appears in the OpenAPI page.

## M5 — Security
- [x] Keycloak in Compose with a realm export; roles CUSTOMER, SELLER, ADMIN
- [x] Resource server with JWT; per-order rules in the application layer (customers see only their orders)
- [x] Security tests for allowed and denied cases
- Done when: an unauthenticated call is 401, a wrong role is 403, both tested.

## M6 — Performance
- [ ] k6 baseline: p95 latency and throughput for the read endpoints
- [ ] Fix N+1 queries (entity graphs or fetch joins), add indexes from EXPLAIN plans
- [ ] Redis cache for product and seller reads, with eviction on change
- [ ] k6 again; before/after table in the README
- Done when: the README shows measured before/after numbers.

## M7 — Events
- [ ] Outbox table written in the same transaction as the order change
- [ ] Relay publishes OrderCreated and OrderStatusChanged to Kafka; at-least-once, idempotent key
- [ ] Replayer: replays Olist history as live API traffic at N× speed
- [ ] Integration test with Testcontainers Kafka
- Done when: killing the app mid-publish loses no events (test or documented drill).

## M8 — Operations and showcase
- [ ] Micrometer → Prometheus → Grafana dashboard in Compose
- [ ] Docker image (layered jar or buildpacks) pushed to GHCR from CI; Codecov badge
- [ ] docs/architecture.md: component diagram, order-lifecycle state diagram, outbox sequence diagram (Mermaid)
- [ ] README complete: architecture diagram, results with numbers and screenshots, quickstart, decisions
- [ ] repo public and pinned; CV updated

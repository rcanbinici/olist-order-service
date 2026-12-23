# olist-order-service

Production-style Spring Boot 4 service for orders and payments on ~100k real e-commerce orders,
publishing every change to Kafka through a transactional outbox.

> Work in progress — see [docs/PLAN.md](docs/PLAN.md).

## Architecture
_Diagram arrives with M2._

## Results
_Import benchmark (M3), load-test before/after (M6), Grafana dashboard (M8)._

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

## Data
[Olist Brazilian E-Commerce Public Dataset](https://www.kaggle.com/datasets/olistbr/brazilian-ecommerce),
licensed CC BY-NC-SA 4.0. Downloaded by a script; not stored in this repository.

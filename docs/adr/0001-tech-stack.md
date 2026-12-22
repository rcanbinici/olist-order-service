# ADR-0001: Technology stack

Date: 2026-12-22 · Status: accepted

## Context
A portfolio service that has to match what Java backend postings ask for (Spring Boot, Kafka,
PostgreSQL, Redis, Docker, CI/CD in most of 16 postings reviewed) and stay small enough to finish in
about six weeks of part-time work.

## Decision
- Java 25, the current LTS: a modern baseline, virtual threads available.
- Spring Boot 4.2 (Spring Framework 7): the supported line; 3.5 open-source support ended June 2026.
- Maven, not Gradle: more common in the target job market and simpler to read.
- PostgreSQL 17 with Flyway: schema as versioned SQL, validated by Hibernate at start-up.
- No Lombok: records for DTOs, explicit entities. Less magic to review and learn from.
- Package by feature, not by layer: each feature's code sits together.
- Olist's 32-character ids kept as `String` natural keys, so imported data and API ids match.
- Testcontainers for every test that touches infrastructure; no H2, so tests run on the real database.

## Consequences
- Most examples online still target Spring Boot 3, so code is checked against the Boot 4.0 migration guide (modular starters, Jackson 3, `@MockitoBean`, `RestClient`).
- Docker must be running for `./mvnw verify`.

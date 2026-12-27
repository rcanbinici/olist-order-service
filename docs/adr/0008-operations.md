# ADR-0008: Operations

Date: 2026-12-28 · Status: accepted

## Context

After M7 the service had its features, but it ran only from the sources, and its state was visible only in the logs. The
one metric of its own, the number of unpublished events, was not collected anywhere. Milestone M8 had to answer four
questions:

- **What is the service doing?** Above all: do the events reach Kafka, and does the relay keep up?
- **How does it run somewhere else** than in the IDE, on amd64 and arm64, with a known memory limit?
- **What happens when something fails:** a dependency, the memory, a malformed request, a vulnerable library?
- **Which gaps were left open?** ADR-0004 left Swagger UI on in every profile, and ADR-0007 left the answers to requests
  that the firewall rejects.

A cloud deployment, tracing and alerting are not part of this project.

## Decision

### Ports, probes and metrics

1. **A management port of its own, 8081.** Health details and metrics show the inside of the service: endpoints, error
   rates, pool sizes. On the API's port, one wrong security rule would publish them. Prometheus could send a token, but
   then the monitoring would depend on Keycloak; so the port needs none and listens only on 127.0.0.1 by default.
   `/actuator/**` does not exist on the main port.

2. **Two probes on the main port.** `/livez` says whether the process works and `/readyz` whether it can serve requests,
   which includes the database. They are where the requests go, so they also prove that this port answers. Redis and
   Kafka are not part of `/readyz`: the cache is optional and the outbox keeps the events, so taking the service out of
   rotation would turn a small failure into an outage.

3. **Metrics with Micrometer and Prometheus.** HTTP latencies are histograms, because percentiles that each instance
   computes itself cannot be combined. The service adds counters for created orders, status changes, repeated and reused
   idempotency keys, and published and failed events, a timer for the relay, and two gauges for the outbox: how many
   events wait, and for how long. Tags come from small fixed sets, never from ids, because every value is a time series
   of its own. The gauges are refreshed every ten seconds and not by the scrape, so the metrics stay available when the
   database does not answer.

4. **Two static scrape jobs**, one for the application on the host and one for the container. Only one can run, so the
   other is always `DOWN`. DNS discovery would have hidden the missing one, but Prometheus kept the last address of a
   removed container as a target until it was restarted. Port 8081 of the container is not published, so the same
   application is never scraped twice.

5. **The dashboard is a file.** Grafana loads the data source and the dashboard from the repository, so they are
   reviewed like code, and changes in the browser are lost on purpose. A test checks that every metric the dashboard
   uses is exported by the application, because a renamed metric would otherwise only leave a panel empty.

### The container image

6. **A hand-written, multi-stage Dockerfile.** Buildpacks need no Dockerfile, but hide the choices below. The first
   stage builds the jar with the JDK; the image contains only the result. The first stage always runs on the
   architecture of the build machine, because the jar is the same for all: Maven under emulation would be slow for no
   gain.

7. **Layers from rarely to often changed:** dependencies, Spring Boot loader, snapshot dependencies, application. A fat
   jar would be one layer of about 100 MB that every code change replaces.

8. **Eclipse Temurin 25 JRE on Ubuntu 26.04**, the tag with the name of the Ubuntu release, so an update never changes
   the operating system. Both base images are pinned by digest. The process runs as UID 10001 without a login shell, and
   the files belong to root, so it cannot change itself.

9. **The health check asks `/livez`,** not `/readyz`: something may restart the container because of it, which would not
   repair a database. The image has no curl, so Bash talks to the port; installing a package only for this would add
   something to patch.

10. **Memory follows the container.** The heap may use 75% of the limit (`MaxRAMPercentage`), which is 768 MB in
    Compose, instead of a fixed `-Xmx` that nobody adjusts with the limit. When the heap runs out, the JVM exits
    (`ExitOnOutOfMemoryError`), and Compose restarts the container. Otherwise only the thread that needed memory might
    die, for example the one that publishes events, while `/livez` still says `UP`.

### CI

11. **Two jobs after the tests.** `image-scan` builds the amd64 image and scans it with Trivy; a critical vulnerability
    that has a fix fails the job. One without a fix does not, because nobody could act on it. `image-push` runs only on
    `main`, builds amd64 and arm64, and pushes them to GHCR with the commit SHA and `latest` as tags.

12. **Least privilege.** `image-push` is the only job with `packages: write`, so the scanner never runs with a token
    that may push. It does not read the build cache, which a compromised scan job could have written. Every action is
    pinned to a commit SHA, with the version in a comment, because a tag can be moved to other code.

### Compose

13. **The service is in the profile `app`,** so `docker compose up -d` still starts only what development needs, and the
    application runs in the IDE. It waits only for PostgreSQL, because it starts and works without the others.

14. **One issuer, two addresses.** Tokens come from `http://localhost:8180`, and this is the issuer the service checks.
    Inside the container that address is the container itself, so the signing keys come from `keycloak:8080`. With
    `keycloak:8080` as the issuer, the same token would work only for one of the two ways to run the service.

15. **A second Kafka listener.** Kafka sends a client to the advertised address after the first contact, so each network
    needs its own: `localhost:9092` for the host and `kafka:29092` for the containers, which is not published. The
    health check runs `kafka-cluster.sh api-versions` with a timeout of 8 seconds, a full round trip of the Kafka
    protocol, in place of a tool that Kafka has deprecated; a TCP check would also pass for a broker that accepts
    connections but does not answer, and `docker compose up --wait` would then return too early.

### Hardening

16. **The firewall answers with problem details.** Spring Security rejects paths such as `//` or `/./` before a
    controller runs, so no exception handler sees them. A `RequestRejectedHandler` answers 400 `malformed-request` on
    both ports. It logs only at debug level, because anyone can send such requests, as many as they like.

17. **A `prod` profile** that switches off the OpenAPI document and Swagger UI, and does nothing else. The Compose
    service keeps the default profile, because it is part of the development stack.

18. **OpenAPI examples from the real handlers.** Every documented error has an example, made by the code that answers
    the real error. Examples written by hand would drift from it. An operation without examples fails the tests.

19. **Tomcat's HTML 400 stays.** What Tomcat cannot parse, it answers before any code of the service runs. Normal
    clients do not send such requests, so this is a documented limit and not a workaround; see [Malformed
    requests](../architecture.md#malformed-requests).

20. **Dependabot, so that pinned does not mean outdated.** Weekly, with one grouped pull request each for actions, Maven
    and Docker. A release must be seven days old, so that a broken or compromised one can be noticed first. New major
    versions are ignored for Maven and Docker, where each is a task of its own, but not for actions, where they mostly
    follow the runtime GitHub supports.

## Consequences

- **Measured** with the container on the laptop, in a replay of 100 orders at 2.5 requests per second:
  - Kafka was stopped for 62 seconds. Creates and status changes went on, `/readyz` still answered 200 after a minute,
    and up to 192 events waited. 14 seconds after the start command for Kafka, 2 were left. All 584 events were
    published, and those of each of the 99 new orders have the versions 0..n without gaps. One order without items was
    skipped.
  - The memory of the container peaked at 476 MiB of 768 MiB. The peak came at the end of four minutes, so it is not an
    upper limit.
  - `docker compose stop app` took 1.3 to 2.2 seconds in three runs, without load.
  - With a heap of 24 MB the JVM ended with exit code 3. The restart after it is Compose's `unless-stopped` policy.
  - The application layer has 238 kB and the dependency layer 103 MB, of 461 MB in all layers, unpacked.
- **[ADR-0004](0004-api-design.md) is amended:** requests that the firewall rejects get a problem document, the `prod`
  profile has no Swagger UI, and documented errors have examples. **[ADR-0007](0007-order-events.md) is amended:** its
  open points for M8 are resolved, and the rejected requests had in fact been answered with 401, not 500.
- **Costs.** Prometheus and Grafana may use 768 MB together, on a laptop that also runs everything else. One of the two
  scrape jobs is always `DOWN`, which has to be explained. The base images and actions change only when somebody merges
  the pull requests of Dependabot.
- **Limits.** The arm64 image contains the same jar, but it is not scanned or started in CI. A vulnerability without a
  fix does not fail the build, and one found later is noticed only by the next run. There are no alerts: somebody has to
  look at the dashboard. The limits of the metrics are in [Metrics](../architecture.md#metrics).

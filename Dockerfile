# syntax=docker/dockerfile:1

# The tags name the Ubuntu release, so that a rebuild gets patches but never another operating system. Use the same
# release in both stages.

# The jar is the same for every architecture, so this stage always runs on the architecture of the build machine.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk-resolute AS build
WORKDIR /build
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/ src/
# No tests here: CI runs them before it builds the image.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B package -DskipTests
RUN cp target/*.jar application.jar \
    && java -Djarmode=tools -jar application.jar extract --layers --destination extracted

FROM eclipse-temurin:25-jre-resolute
LABEL org.opencontainers.image.source="https://github.com/rcanbinici/olist-order-service" \
      org.opencontainers.image.title="olist-order-service" \
      org.opencontainers.image.description="Order and payment service on the Olist e-commerce dataset"

# A fixed UID, so that it can be named outside the image, for example in a security policy.
RUN groupadd --gid 10001 app \
    && useradd --uid 10001 --gid app --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin app

WORKDIR /application
# From what changes least to what changes most: a code change rebuilds only the last layer. The files belong to root, so
# the application cannot change itself.
COPY --from=build /build/extracted/dependencies/ ./
COPY --from=build /build/extracted/spring-boot-loader/ ./
COPY --from=build /build/extracted/snapshot-dependencies/ ./
COPY --from=build /build/extracted/application/ ./

USER 10001:10001
EXPOSE 8080

# Liveness only: something may restart the container because of it, which would not help when the database is down.
# The image has no curl or wget, so bash talks to the port itself.
HEALTHCHECK --interval=10s --timeout=5s --retries=3 --start-period=90s --start-interval=2s \
    CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /livez HTTP/1.0\\r\\n\\r\\n' >&3 && head -n 1 <&3 | grep -q ' 200 '"]

# The exec form makes java process 1, which gets the SIGTERM of "docker stop" and shuts down gracefully. The heap follows
# the memory limit of the container; more JVM options can be passed in JAVA_TOOL_OPTIONS.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "application.jar"]

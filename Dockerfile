# syntax=docker/dockerfile:1
# Teknuro SOAP Bridge: the runtime plus one connector (ADR-0005). SPEC A13, CONSTRAINTS C16/C17.
#   docker build --build-arg CONNECTOR=synthetic-person -t teknuro-soap-bridge:local .

# --- build: compile and run the unit tests (ITs run in scripts/check.sh) ---
FROM eclipse-temurin:25-jdk AS build
# The Maven Wrapper needs unzip to fetch the .zip whose SHA-256 is pinned in maven-wrapper.properties; without it,
# it falls back to the .tar.gz and the checksum check fails. Build stage only: the run image gets no extra tools.
RUN apt-get update && apt-get install -y --no-install-recommends unzip && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY bridge-testkit/ bridge-testkit/
COPY bridge-runtime/ bridge-runtime/
COPY connectors/ connectors/
ARG CONNECTOR=synthetic-person
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp -pl "connectors/${CONNECTOR}" -am package \
    && mkdir /out \
    && cp bridge-runtime/target/bridge-runtime-*-exec.jar /out/bridge.jar \
    && cp "connectors/${CONNECTOR}/target/connector-${CONNECTOR}-"*.jar /out/

# --- run: JRE only, non-root, works with a read-only root filesystem (writes only to /tmp) ---
FROM eclipse-temurin:25-jre
# Pick up Ubuntu security fixes the base image doesn't carry yet (C16: fixed CVEs must not ship). No new packages.
RUN apt-get update && apt-get upgrade -y --no-install-recommends && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /out/bridge.jar /app/bridge.jar
# The connector is its own layer: a new connector version rebuilds only this layer.
COPY --from=build /out/connector-*.jar /app/connectors/
USER 10001:10001
EXPOSE 8080 8081
ENTRYPOINT ["java", "-Dloader.path=/app/connectors", "-Djava.io.tmpdir=/tmp", "-jar", "/app/bridge.jar"]

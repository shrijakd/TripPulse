# syntax=docker/dockerfile:1.7
#
# One Dockerfile for every TripPulse service:
#   docker build --build-arg MODULE=ingestion-service -t trippulse/ingestion-service .
#
# Stage 1 builds inside Docker, so `docker compose up` needs no local JDK or Maven.
# The Maven repository is a BuildKit cache mount: dependencies download once, not per build.
# The ops dashboard's UI is built by Maven too (a pinned Node in target/); npm's cache is mounted.
# Stage 2 is a small JRE image running as a non-root user, with the Spring Boot jar split into
# layers so that a code change only rebuilds the thin "application" layer.

FROM maven:3.9.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /workspace
COPY . .
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.npm \
    { test -n "${MODULE}" || { echo "MODULE build arg is required"; exit 1; }; } \
 && mvn -B -q -U -pl "${MODULE}" -am package -DskipTests \
 && java -Djarmode=tools -jar "${MODULE}"/target/"${MODULE}"-*.jar extract --layers --launcher --destination /extracted

FROM eclipse-temurin:21-jre-alpine
# libstdc++: Kafka Streams' RocksDB state store is a native library. rocksdbjni ships a musl build
# for Alpine, but it links against libstdc++, which the slim JRE image does not include (~2 MB).
RUN apk add --no-cache libstdc++ \
 && addgroup -S -g 10001 trippulse && adduser -S -u 10001 -G trippulse trippulse
WORKDIR /app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
# A fixed numeric uid: Kubernetes can then verify runAsNonRoot (it cannot for a user name).
USER 10001:10001
# Size the heap from the container's memory limit; crash fast (and get restarted) on OOM.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError" \
    SERVER_PORT=8080
EXPOSE 8080
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]

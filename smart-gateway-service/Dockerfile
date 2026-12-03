# syntax=docker/dockerfile:1
# Build:  docker build -t heimdall/smart-gateway-service smart-gateway-service    (or: docker compose --profile app build)

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Dependencies first, so a source change doesn't re-download them; the cache mount keeps
# ~/.m2 between builds.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q package -Dmaven.test.skip=true \
    && cp target/smart-gateway-service-*.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:21-jre
RUN groupadd --gid 10001 heimdall && useradd --uid 10001 --gid heimdall --no-create-home --shell /usr/sbin/nologin heimdall
WORKDIR /app
# Layers that change least go first.
COPY --from=build /src/extracted/dependencies/ ./
COPY --from=build /src/extracted/spring-boot-loader/ ./
COPY --from=build /src/extracted/snapshot-dependencies/ ./
COPY --from=build /src/extracted/application/ ./
USER 10001
# In a container: JSON logs, and metrics reachable by other containers on the private network
# (the port is still never published to the host).
ENV GATEKEEPER_LOG_FORMAT=ecs \
    GATEKEEPER_METRICS_ADDRESS=0.0.0.0 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8080 9080
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]

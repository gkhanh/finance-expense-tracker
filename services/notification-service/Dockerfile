# syntax=docker/dockerfile:1
# notification-service image. Build from the repository root (the Gradle build spans the repo):
#   docker build -f services/notification-service/Dockerfile -t finance-tracker/notification-service .
# Same shape as identity-service: see that Dockerfile for why each step is there.

# ---- Build ----
# The build runs on the builder's own processor; the jar runs anywhere. Only the last stage
# is for the target, so an x86 server image builds fast on an ARM Mac.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk AS build
WORKDIR /workspace
COPY gradlew settings.gradle build.gradle gradle.properties ./
COPY gradle gradle
COPY buildSrc buildSrc
COPY libs libs
COPY services services
# "locked": Compose builds the services at the same time, and Gradle cannot share its cache
# between containers. One waits for the other instead of failing.
RUN --mount=type=cache,target=/root/.gradle,sharing=locked \
    chmod +x gradlew && ./gradlew --no-daemon :services:notification-service:bootJar
RUN java -Djarmode=tools -jar services/notification-service/build/libs/app.jar \
        extract --layers --destination /layers

# ---- Runtime: JRE only, non-root ----
FROM eclipse-temurin:25-jre
RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --home-dir /app --shell /usr/sbin/nologin app
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER app
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8084
ENTRYPOINT ["java", "-jar", "app.jar"]

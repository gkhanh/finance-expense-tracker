# syntax=docker/dockerfile:1
# identity-service image. Build from the repository root (the Gradle build spans the repo):
#   docker build -f services/identity-service/Dockerfile -t finance-tracker/identity-service .

# ---- Build: compile and package with the Gradle wrapper ----
# The build runs on the builder's own processor; the jar runs anywhere. Only the last stage
# is for the target, so an x86 server image builds fast on an ARM Mac.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk AS build
WORKDIR /workspace
COPY gradlew settings.gradle build.gradle gradle.properties ./
COPY gradle gradle
COPY buildSrc buildSrc
COPY libs libs
COPY services services
# The cache mount keeps downloaded dependencies between builds (not stored in the image).
# "locked": Compose builds the services at the same time, and Gradle cannot share its cache
# between containers. One waits for the other instead of failing.
RUN --mount=type=cache,target=/root/.gradle,sharing=locked \
    chmod +x gradlew && ./gradlew --no-daemon :services:identity-service:bootJar
# Split the jar into layers: dependencies change rarely, our code changes often. Docker then
# re-ships only the small application layer on a typical release.
RUN java -Djarmode=tools -jar services/identity-service/build/libs/app.jar \
        extract --layers --destination /layers

# ---- Runtime: JRE only, non-root ----
FROM eclipse-temurin:25-jre
RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --home-dir /app --shell /usr/sbin/nologin app \
    && mkdir -p /app/data/avatars \
    && chown -R app:app /app/data
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER app
# Heap follows the container memory limit; crash fast on OOM and let Docker restart us.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError" \
    AVATAR_DIR=/app/data/avatars
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "app.jar"]

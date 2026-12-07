# syntax=docker/dockerfile:1
# Build context: backend/ (docker build -f backend/Dockerfile backend)

# ---- Build: JDK 21 + Gradle wrapper, tests are skipped (CI runs them) ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

# Dependencies first so the layer survives source-only changes.
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew --no-daemon --console=plain dependencies > /dev/null

COPY src src
# Version-agnostic: take the single executable jar, never the plain one.
RUN ./gradlew --no-daemon --console=plain bootJar -x test \
    && jar="$(ls build/libs/*.jar | grep -v -- '-plain\.jar$')" \
    && test "$(echo "$jar" | wc -l)" -eq 1 \
    && mv "$jar" /workspace/app.jar

# ---- Runtime: JRE 21 only, unprivileged user ----
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S -g 10001 app && adduser -S -u 10001 -G app -H -s /sbin/nologin app
WORKDIR /app
COPY --from=build --chown=app:app /workspace/app.jar /app/app.jar
USER 10001:10001

EXPOSE 8080
# Liveness plus database reachability; the actuator exposes nothing else and carries no details.
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health || exit 1

# Arguments pass through: `docker compose run --rm backend --bootstrap-superadmin` runs the one-off bootstrap.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]

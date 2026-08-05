# syntax=docker/dockerfile:1.7

# ---- Stage 1: dependency cache -------------------------------------------------
# Copying the build scripts before the source means a source-only change reuses the
# resolved dependency layer instead of re-downloading the world on every commit.
FROM eclipse-temurin:21-jdk-alpine AS deps
WORKDIR /build
COPY gradlew ./
COPY gradle ./gradle
COPY settings.gradle.kts build.gradle.kts gradle.properties ./
RUN ./gradlew --no-daemon dependencies || true

# ---- Stage 2: build ------------------------------------------------------------
FROM deps AS build
COPY src ./src
RUN ./gradlew --no-daemon clean bootJar -x test

# ---- Stage 3: layered extraction ------------------------------------------------
# Spring's layered jar splits dependencies from application classes, so a code change
# only invalidates the last (small) layer at pull time.
FROM eclipse-temurin:21-jre-alpine AS extract
WORKDIR /app
COPY --from=build /build/build/libs/*.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --launcher --layers --destination extracted

# ---- Stage 4: healthcheck binary ------------------------------------------------
# distroless has no shell and no wget/curl, so HEALTHCHECK needs its own static
# binary. Pulled from busybox rather than adding a whole extra tool to the runtime
# image; only the one binary is copied into the final stage below.
FROM busybox:1.36-uclibc AS healthcheck

# ---- Stage 5: runtime ------------------------------------------------------------
# distroless: no shell, no package manager. Removes an entire class of
# post-exploitation tooling from the image.
FROM gcr.io/distroless/java21-debian12:nonroot AS runtime
WORKDIR /app
COPY --from=extract /app/extracted/dependencies/ ./
COPY --from=extract /app/extracted/spring-boot-loader/ ./
COPY --from=extract /app/extracted/snapshot-dependencies/ ./
COPY --from=extract /app/extracted/application/ ./
COPY --from=healthcheck /bin/wget /usr/local/bin/wget

USER nonroot:nonroot
EXPOSE 8080

ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

HEALTHCHECK --interval=15s --timeout=5s --start-period=40s --retries=5 \
    CMD ["/usr/local/bin/wget", "--spider", "-q", "http://localhost:8080/actuator/health"]

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]

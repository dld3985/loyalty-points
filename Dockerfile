# syntax=docker/dockerfile:1

# Build on the same Java release the service targets (21), independent of the host toolchain.
# Tests, formatting, style and coverage are checked by ./mvnw verify, not here: this stage only compiles
# and packages what such a build has already accepted.
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /workspace
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/main/ src/main/
RUN --mount=type=cache,target=/root/.m2 \
    sh ./mvnw -B -q -DskipTests -Dspotless.check.skip=true -Dcheckstyle.skip=true -Djacoco.skip=true package \
 && cp target/loyalty-points-*.jar application.jar \
 && java -Djarmode=tools -jar application.jar extract --layers --destination extracted

FROM eclipse-temurin:21-jre-alpine
# Take the operating-system security fixes published since the base image was built, then
# add a fixed numeric, unprivileged identity; nothing in the image is writable by it.
RUN apk upgrade --no-cache \
 && addgroup -S -g 10001 loyalty && adduser -S -u 10001 -G loyalty -H -s /sbin/nologin loyalty
WORKDIR /application
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./
USER 10001:10001
EXPOSE 8080
# Liveness for plain Docker. Compose overrides this with a readiness check; orchestrators use their own probes.
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=5 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health/liveness || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-Djava.io.tmpdir=/tmp", "-jar", "application.jar"]

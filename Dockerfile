# One Dockerfile for the three Java services. SERVICE picks which one:
#   docker build --build-arg SERVICE=booking-service -t tutorly-booking .
# Tests already ran in GitHub Actions; this only packages (maven.test.skip: not even compiled).

# Build stage: Maven builds common and the chosen service into one jar.
FROM maven:3.9-eclipse-temurin-21 AS build
ARG SERVICE
WORKDIR /src
# every module's pom, because the parent lists them all
COPY pom.xml .
COPY common/pom.xml common/
COPY auth-service/pom.xml auth-service/
COPY catalog-service/pom.xml catalog-service/
COPY booking-service/pom.xml booking-service/
COPY gateway/pom.xml gateway/
COPY common/src common/src
COPY ${SERVICE}/src ${SERVICE}/src
# the cache mount keeps downloaded libraries between builds on the same machine
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -Dmaven.test.skip=true -pl ${SERVICE} -am package

# Run stage: a JRE and the jar. No Maven, no source, no password; every secret is an env var at run time.
FROM eclipse-temurin:21-jre-jammy
ARG SERVICE
WORKDIR /app
RUN useradd --system --uid 10001 app
COPY --from=build /src/${SERVICE}/target/app.jar app.jar
USER app
EXPOSE 8080
# the compose file's healthcheck asks this; curl is in the base image
HEALTHCHECK --interval=10s --timeout=3s --start-period=120s --retries=3 \
  CMD curl -fs http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]

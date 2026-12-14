package com.endev.tutoring.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Reads the yaml files as written, so a password or URL cannot drift into the wrong one.
class ProfileFilesTest {

    private static PropertySource<?> yaml(String file) throws IOException {
        List<PropertySource<?>> documents = new YamlPropertySourceLoader()
                .load(file, new ClassPathResource(file));
        assertEquals(1, documents.size(), file + " should be one yaml document");
        return documents.get(0);
    }

    private static String text(PropertySource<?> source, String key) {
        Object value = source.getProperty(key);
        return value == null ? null : value.toString();
    }

    @Nested
    @DisplayName("application.yaml")
    class Shared {

        @Test
        void holdsNoConnectionDetailsAndDefaultsToDev() throws IOException {
            PropertySource<?> shared = yaml("application.yaml");
            assertAll(
                    () -> assertEquals("dev", text(shared, "spring.profiles.default")),
                    () -> assertNull(shared.getProperty("spring.profiles.active"), "never commit an active profile"),
                    () -> assertNull(shared.getProperty("spring.datasource.url")),
                    () -> assertNull(shared.getProperty("spring.datasource.password")),
                    () -> assertNull(shared.getProperty("app.downstream.base-url")),
                    () -> assertNull(shared.getProperty("app.jwt.secret"), "the JWT secret is per profile"),
                    () -> assertEquals("tutoring", text(shared, "app.jwt.issuer")),
                    () -> assertEquals("validate", text(shared, "spring.jpa.hibernate.ddl-auto")),
                    () -> assertEquals("false", text(shared, "spring.jpa.open-in-view")));
        }

        @Test
        void exposesHealthInfoPrometheusAndHidesHealthDetails() throws IOException {
            PropertySource<?> shared = yaml("application.yaml");
            assertAll(
                    () -> assertEquals("health,info,prometheus", text(shared, "management.endpoints.web.exposure.include")),
                    () -> assertEquals("never", text(shared, "management.endpoint.health.show-details")));
        }

        @Test
        void logsTheCorrelationIdAndFallsBackToPort8080() throws IOException {
            PropertySource<?> shared = yaml("application.yaml");
            assertAll(
                    () -> assertEquals("%5p correlationId=%X{correlationId:-}", text(shared, "logging.pattern.level")),
                    () -> assertEquals("${PORT:8080}", text(shared, "server.port")));
        }

        @Test
        void disablesBootErrorDetails() throws IOException {
            PropertySource<?> shared = yaml("application.yaml");
            assertAll(
                    () -> assertEquals("never", text(shared, "server.error.include-stacktrace")),
                    () -> assertEquals("never", text(shared, "server.error.include-message")),
                    () -> assertEquals("never", text(shared, "server.error.include-binding-errors")),
                    () -> assertEquals("false", text(shared, "server.error.include-exception")));
        }
    }

    @Nested
    @DisplayName("application-dev.yaml")
    class Dev {

        @Test
        void isTheLaptop() throws IOException {
            PropertySource<?> dev = yaml("application-dev.yaml");
            assertAll(
                    () -> assertEquals("jdbc:postgresql://localhost:5435/booking", text(dev, "spring.datasource.url")),
                    () -> assertEquals("booking", text(dev, "spring.datasource.username")),
                    () -> assertEquals("booking", text(dev, "spring.datasource.password")),
                    () -> assertEquals("http://localhost:9090", text(dev, "app.downstream.base-url")),
                    () -> assertEquals("2s", text(dev, "app.downstream.timeout")));
        }

        @Test
        void holdsAClassroomJwtSecretOfAtLeast32Characters() throws IOException {
            String secret = text(yaml("application-dev.yaml"), "app.jwt.secret");
            assertTrue(secret != null && secret.length() >= 32, "dev secret is too short");
        }
    }

    @Nested
    @DisplayName("application-prod.yaml")
    class Prod {

        @Test
        void readsTheEnvironmentWithNoDefaultSecret() throws IOException {
            PropertySource<?> prod = yaml("application-prod.yaml");
            assertAll(
                    () -> assertEquals("${CSS_DB_URL}", text(prod, "spring.datasource.url")),
                    () -> assertEquals("${CSS_DB_USER}", text(prod, "spring.datasource.username")),
                    () -> assertEquals("${CSS_DB_PASSWORD}", text(prod, "spring.datasource.password")),
                    () -> assertEquals("${CSS_PAYMENT_URL}", text(prod, "app.downstream.base-url")),
                    () -> assertEquals("${CSS_KAFKA_SERVERS}", text(prod, "spring.kafka.bootstrap-servers")),
                    () -> assertEquals("${CSS_JWT_SECRET}", text(prod, "app.jwt.secret")));
        }

        // ${NAME} with no ":default" after the name
        private static final Pattern NO_DEFAULT = Pattern.compile("\\$\\{([A-Z0-9_]+)}");

        // The VPS starts this profile with the variables deploy/compose.yaml gives booking-service.
        // Every ${NAME} without a default must be one of them, or the jar stops at boot (PR #47).
        @Test
        void everyVariableItNeedsIsSetOnTheServer() throws IOException {
            String prod = new ClassPathResource("application-prod.yaml").getContentAsString(StandardCharsets.UTF_8);
            PropertySource<?> server = new YamlPropertySourceLoader()
                    .load("compose", new FileSystemResource("../deploy/compose.yaml")).get(0);
            List<String> needed = NO_DEFAULT.matcher(prod).results().map(match -> match.group(1)).toList();
            List<String> missing = needed.stream()
                    .filter(name -> !server.containsProperty("services.booking-service.environment." + name))
                    .toList();
            assertAll(
                    () -> assertTrue(needed.contains("CSS_DB_URL"), "the scan found no variable"),
                    () -> assertTrue(missing.isEmpty(),
                            "application-prod.yaml needs, deploy/compose.yaml does not set: " + missing));
        }
    }

    @Nested
    @DisplayName("src/main/java")
    class JavaSources {

        // a quoted string that starts like a connection address
        private static final Pattern URL_LITERAL = Pattern.compile("\"(jdbc:|https?://)");

        @Test
        void hasNoUrlStringLiteral() throws IOException {
            List<Path> offenders;
            try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
                offenders = files.filter(path -> path.toString().endsWith(".java"))
                        .filter(ProfileFilesTest::containsUrlLiteral)
                        .toList();
            }
            assertTrue(offenders.isEmpty(), "URL literals belong in yaml: " + offenders);
        }

        // a reviewer who greps for the dev secret finds it in yaml only, and no password is stored as text
        @Test
        void hasNoJwtSecretAndNoNoopPassword() throws IOException {
            String devSecret = text(yaml("application-dev.yaml"), "app.jwt.secret");
            List<Path> offenders;
            try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
                offenders = files.filter(path -> path.toString().endsWith(".java"))
                        .filter(path -> {
                            String source = read(path);
                            return source.contains(devSecret) || source.contains("{noop}");
                        })
                        .toList();
            }
            assertTrue(offenders.isEmpty(), "secret or {noop} in Java: " + offenders);
        }
    }

    private static boolean containsUrlLiteral(Path file) {
        return JavaSources.URL_LITERAL.matcher(read(file)).find();
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }
}

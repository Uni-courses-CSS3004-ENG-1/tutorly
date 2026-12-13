package com.endev.tutoring.gateway;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The page Caddy serves from site/, as `npm run build` wrote it, and the Caddyfile that routes the API.
class SitePageTest {

    private static final Path SITE = Path.of("site");

    private static String read(Path file) throws IOException {
        return Files.readString(file);
    }

    // exactly three files: no hashed chunks, nothing the gateway would serve by surprise
    @Test
    void theBuildIsThreeFiles() throws IOException {
        try (Stream<Path> files = Files.list(SITE)) {
            assertEquals(List.of("app.css", "app.js", "index.html"),
                    files.map(path -> path.getFileName().toString()).sorted().toList());
        }
    }

    // index.html is the shell React draws into; the product, roles and the password field live in app.js
    @Test
    void indexIsOurPageNotSpringsLoginForm() throws IOException {
        String index = read(SITE.resolve("index.html"));
        String script = read(SITE.resolve("app.js"));
        assertAll(
                () -> assertTrue(index.contains("Tutoring marketplace")),
                () -> assertTrue(index.contains("<div id=\"root\">")),
                () -> assertTrue(index.contains("src=\"/app.js\"")),
                () -> assertTrue(index.contains("href=\"/app.css\"")),
                () -> assertFalse(index.contains("Please sign in")),
                () -> assertTrue(script.contains("STUDENT") && script.contains("TUTOR")),
                () -> assertTrue(script.contains("/api/v1/auth/login") && script.contains("/api/v1/auth/refresh")),
                () -> assertTrue(script.contains("\"password\"")));
    }

    // the token stays in memory: the script never writes it anywhere a script on the page could read later
    @Test
    void theScriptSendsTheTokenAndStoresNothing() throws IOException {
        String script = read(SITE.resolve("app.js"));
        assertAll(
                () -> assertTrue(script.contains("Authorization")),
                () -> assertTrue(script.contains("X-Correlation-Id")),
                () -> assertFalse(script.contains("localStorage.")),
                () -> assertFalse(script.contains("sessionStorage.")),
                () -> assertFalse(script.contains("document.cookie")));
    }

    // every API path the page calls has exactly one owner in the Caddyfile
    @Test
    void theCaddyfileRoutesEachApiToItsService() throws IOException {
        String caddy = read(Path.of("Caddyfile"));
        assertAll(
                () -> assertTrue(caddy.contains("@auth path /api/v1/auth/* /api/me")),
                () -> assertTrue(caddy.contains("@catalog path /api/v1/tutors /api/v1/tutors/* "
                        + "/api/v1/students /api/v1/students/* /api/v1/account")),
                () -> assertTrue(caddy.contains("@booking path /api/v1/lessons /api/v1/lessons/*")),
                () -> assertTrue(caddy.contains("lb_policy round_robin")),
                () -> assertTrue(caddy.contains("import balanced auth-service")),
                () -> assertTrue(caddy.contains("import balanced catalog-service")),
                () -> assertTrue(caddy.contains("import balanced booking-service")));
    }
}

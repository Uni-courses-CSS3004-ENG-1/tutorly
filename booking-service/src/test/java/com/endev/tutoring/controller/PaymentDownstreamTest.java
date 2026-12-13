package com.endev.tutoring.controller;

import com.endev.tutoring.BookingServiceApplication;
import com.endev.tutoring.model.LessonId;
import com.endev.tutoring.service.LessonRegistrationService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.endev.tutoring.security.TestTokens.tutor;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// The README "Downstream" column, end to end: the real HttpPaymentClient, PostgreSQL, and a payment
// provider played by the JDK's HttpServer. The hold is REQUIRED before CONFIRMED:
//   5xx / 429 / timeout -> 503 DOWNSTREAM, row stays REQUESTED
//   4xx                 -> 422 DOWNSTREAM_REJECTED, row stays REQUESTED
//   2xx                 -> 200 CONFIRMED; a repeat confirm does not call the provider again
@SpringBootTest(classes = BookingServiceApplication.class)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PaymentDownstreamTest {

    private static final String KEY = "LES-2026-0801";

    private static final AtomicInteger answer = new AtomicInteger(201);
    private static final AtomicInteger calls = new AtomicInteger();
    private static final AtomicReference<String> correlationSent = new AtomicReference<>();
    private static HttpServer provider;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LessonRegistrationService registration;

    private UUID lesson;

    // The stub starts before the context, so app.downstream.base-url can point at its random port.
    // The timeout stays the dev 2s: these failures are statuses, not the clock.
    @DynamicPropertySource
    static void paymentProvider(DynamicPropertyRegistry registry) throws IOException {
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/payments/holds", exchange -> {
            calls.incrementAndGet();
            correlationSent.set(exchange.getRequestHeaders().getFirst("X-Correlation-Id"));
            exchange.sendResponseHeaders(answer.get(), -1);
            exchange.close();
        });
        provider.start();
        registry.add("app.downstream.base-url", () -> "http://127.0.0.1:" + provider.getAddress().getPort());
    }

    @AfterAll
    static void stopProvider() {
        provider.stop(0);
    }

    @BeforeEach
    void oneRequestedLesson() {
        jdbc.update("DELETE FROM lesson");
        lesson = registration.create(new LessonId(KEY), "Algebra").id();
        calls.set(0);
        correlationSent.set(null);
    }

    private ResultActions confirm(String correlationId) throws Exception {
        return mvc.perform(post("/api/v1/lessons/{id}/confirm", lesson).with(tutor())
                .header("X-Correlation-Id", correlationId));
    }

    private String storedStatus() {
        return jdbc.queryForObject("SELECT status FROM lesson WHERE id = ?", String.class, lesson);
    }

    @Test
    void aProviderOutageIs503AndTheLessonStaysRequested(CapturedOutput output) throws Exception {
        answer.set(503);

        confirm("tutor-6001")
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("X-Correlation-Id", "tutor-6001"))
                .andExpect(jsonPath("$.code", is("DOWNSTREAM")))
                .andExpect(jsonPath("$.message", is("downstream unavailable")))
                .andExpect(jsonPath("$.correlationId", is("tutor-6001")));

        String line = output.getOut().lines()
                .filter(l -> l.contains("payment hold for " + KEY + " failed"))
                .findFirst().orElse("");
        assertAll(
                () -> assertEquals("REQUESTED", storedStatus(), "a failed hold must not move the row"),
                () -> assertEquals(1, calls.get(), "one POST, no retry"),
                () -> assertEquals("tutor-6001", correlationSent.get(), "the outbound call repeats the id"),
                () -> assertTrue(line.contains("correlationId=tutor-6001"), "log line: " + line),
                () -> assertFalse(line.contains("Algebra"), "the subject reached the log"),
                () -> assertFalse(line.contains("Bearer"), "a token reached the log"));
    }

    @Test
    void tooManyRequestsIsAlso503() throws Exception {
        answer.set(429);

        confirm("tutor-6002").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code", is("DOWNSTREAM")));
        assertAll(
                () -> assertEquals("REQUESTED", storedStatus()),
                () -> assertEquals(1, calls.get()));
    }

    @Test
    void aRefusedHoldIs422AndTheLessonStaysRequested() throws Exception {
        answer.set(400);

        confirm("tutor-6003")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("DOWNSTREAM_REJECTED")))
                .andExpect(jsonPath("$.message", is("downstream rejected the request")))
                .andExpect(jsonPath("$.correlationId", is("tutor-6003")));
        assertAll(
                () -> assertEquals("REQUESTED", storedStatus()),
                () -> assertEquals(1, calls.get()));
    }

    @Test
    void aHeldPaymentConfirmsAndARetryDoesNotHoldAgain() throws Exception {
        answer.set(201);

        confirm("tutor-6004").andExpect(status().isOk()).andExpect(jsonPath("$.status", is("CONFIRMED")));
        confirm("tutor-6005").andExpect(status().isOk()).andExpect(jsonPath("$.status", is("CONFIRMED")));

        assertAll(
                () -> assertEquals("CONFIRMED", storedStatus()),
                () -> assertEquals(1, calls.get(), "the second confirm must not call the provider"));
    }

    // after a 503 the lesson is still REQUESTED, so the tutor can simply try again later
    @Test
    void afterAnOutageTheSameConfirmWorksOnceTheProviderIsBack() throws Exception {
        answer.set(503);
        confirm("tutor-6006").andExpect(status().isServiceUnavailable());

        answer.set(201);
        confirm("tutor-6007").andExpect(status().isOk()).andExpect(jsonPath("$.status", is("CONFIRMED")));

        assertEquals(2, calls.get());
    }
}

package com.endev.tutoring.client;

import com.endev.tutoring.config.ClientConfig;
import com.endev.tutoring.model.DownstreamRejected;
import com.endev.tutoring.model.DownstreamUnavailable;
import com.endev.tutoring.model.LessonId;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// A real socket on 127.0.0.1 (the JDK's own HttpServer, no extra jar), no Spring context, no PostgreSQL.
// The client is built by the same ClientConfig.downstream the bean uses, from RestClient.builder().
class HttpPaymentClientTest {

    private static final LessonId LESSON = new LessonId("LES-2026-0042");

    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> correlationSent = new AtomicReference<>();
    private HttpServer provider;

    @AfterEach
    void forgetTheId() {
        MDC.clear();
    }

    // one /payments/holds handler: count the call, remember the header, then wait and answer
    private URI start(int status, long sleepMillis) throws IOException {
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/payments/holds", exchange -> {
            calls.incrementAndGet();
            correlationSent.set(exchange.getRequestHeaders().getFirst("X-Correlation-Id"));
            try {
                Thread.sleep(sleepMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        provider.start();
        return URI.create("http://127.0.0.1:" + provider.getAddress().getPort());
    }

    private static HttpPaymentClient client(URI baseUrl, Duration timeout) {
        RestClient rest = ClientConfig.downstream(RestClient.builder(), new DownstreamProperties(baseUrl, timeout));
        return new HttpPaymentClient(rest);
    }

    // The provider sleeps one second; the client gives up at 200ms. The yaml still says 2s.
    @Test
    void aSlowProviderTimesOutAsUnavailable() throws IOException {
        try {
            HttpPaymentClient client = client(start(204, 1000), Duration.ofMillis(200));

            long started = System.nanoTime();
            assertThrows(DownstreamUnavailable.class, () -> client.hold(LESSON));
            long waitedMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();

            assertTrue(waitedMillis < 1000, "gave up after " + waitedMillis + "ms, not at the timeout");
            assertEquals(1, calls.get(), "attempted once");
        } finally {
            provider.stop(0);
        }
    }

    // A fast 503: the failure is the status, not the clock. One POST, never a second.
    @Test
    void a503IsUnavailableAfterExactlyOneCall() throws IOException {
        try {
            HttpPaymentClient client = client(start(503, 0), Duration.ofSeconds(2));

            assertThrows(DownstreamUnavailable.class, () -> client.hold(LESSON));
            assertEquals(1, calls.get());
        } finally {
            provider.stop(0);
        }
    }

    @Test
    void a400IsRejectedAfterExactlyOneCall() throws IOException {
        try {
            HttpPaymentClient client = client(start(400, 0), Duration.ofSeconds(2));

            assertThrows(DownstreamRejected.class, () -> client.hold(LESSON));
            assertEquals(1, calls.get());
        } finally {
            provider.stop(0);
        }
    }

    // nothing listens on the port any more: connection refused is "try later" too
    @Test
    void aProviderThatIsDownIsUnavailable() throws IOException {
        URI gone = start(204, 0);
        provider.stop(0);

        assertThrows(DownstreamUnavailable.class, () -> client(gone, Duration.ofSeconds(2)).hold(LESSON));
    }

    // a 2xx in time: no exception, and the request's correlation id went out as a header
    @Test
    void aHoldInTimeSendsTheCorrelationId() throws IOException {
        try {
            HttpPaymentClient client = client(start(201, 0), Duration.ofSeconds(2));
            MDC.put("correlationId", "tutor-4421");

            client.hold(LESSON);

            assertEquals(1, calls.get());
            assertEquals("tutor-4421", correlationSent.get());
        } finally {
            provider.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 503, 504})
    void busyOrBrokenMeansUnavailable(int status) {
        assertInstanceOf(DownstreamUnavailable.class, HttpPaymentClient.map(status));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 404, 409})
    void anyOtherClientErrorMeansRejected(int status) {
        assertInstanceOf(DownstreamRejected.class, HttpPaymentClient.map(status));
    }
}

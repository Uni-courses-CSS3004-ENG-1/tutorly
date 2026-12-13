package com.endev.tutoring.config;

import com.endev.tutoring.BookingServiceApplication;

import com.endev.tutoring.client.DownstreamProperties;
import com.endev.tutoring.client.HttpPaymentClient;
import com.endev.tutoring.client.PaymentPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

// Boots the whole application on the dev profile and reads the values Spring actually bound,
// not the yaml text. Nothing here opens a socket to port 9090: no test confirms a lesson.
@SpringBootTest(classes = BookingServiceApplication.class)
@ActiveProfiles("dev")
class DevProfileTest {

    @Autowired
    private Environment environment;

    @Autowired
    private DownstreamProperties downstream;

    @Autowired
    private PaymentPort payments;

    @Nested
    @DisplayName("the dev profile")
    class Dev {

        @Test
        void isTheOnlyActiveProfile() {
            assertArrayEquals(new String[] {"dev"}, environment.getActiveProfiles());
        }

        @Test
        void bindsTheLaptopDownstream() {
            assertAll(
                    () -> assertEquals(URI.create("http://localhost:9090"), downstream.baseUrl()),
                    () -> assertEquals(Duration.ofSeconds(2), downstream.timeout()));
        }

        @Test
        void usesTheClassroomDatabaseOnLocalhost() {
            assertAll(
                    () -> assertEquals("jdbc:postgresql://localhost:5435/booking",
                            environment.getProperty("spring.datasource.url")),
                    () -> assertEquals("booking", environment.getProperty("spring.datasource.username")));
        }
    }

    @Nested
    @DisplayName("the payment adapter")
    class PaymentAdapter {

        // the port is the real HTTP adapter, built by ClientConfig from the bound values
        @Test
        void isTheHttpClient() {
            assertInstanceOf(HttpPaymentClient.class, payments);
        }
    }
}

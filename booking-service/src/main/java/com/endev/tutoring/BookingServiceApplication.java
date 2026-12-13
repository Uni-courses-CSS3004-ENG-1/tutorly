package com.endev.tutoring;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

// booking-service: lessons, booking and the payment hold. Its own database is booking-db.
// Lives in the root package, so Spring finds its own classes and the ones from common.
@SpringBootApplication
public class BookingServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(BookingServiceApplication.class, args);
    }
}

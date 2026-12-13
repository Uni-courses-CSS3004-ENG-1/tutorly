package com.endev.tutoring;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

// catalog-service: tutors, students and the public catalogue. Its own database is catalog-db.
// Lives in the root package, so Spring finds its own classes and the ones from common.
@SpringBootApplication
public class CatalogServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(CatalogServiceApplication.class, args);
    }
}

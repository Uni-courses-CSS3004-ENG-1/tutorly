package com.endev.tutoring;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

// auth-service: accounts, login and tokens. Its own database is auth-db.
// Lives in the root package, so Spring finds its own classes and the ones from common.
@SpringBootApplication
public class AuthServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuthServiceApplication.class, args);
    }
}

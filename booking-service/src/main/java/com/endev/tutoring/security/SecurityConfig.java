package com.endev.tutoring.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

import static com.endev.tutoring.security.ApiSecurity.STUDENT;
import static com.endev.tutoring.security.ApiSecurity.TUTOR;

// booking-service's rules table. The first matching rule wins; the rest of the chain is ApiSecurity (common).
@Configuration
// the shared part (token check, 401/403 bodies), also for web-slice tests that load only this class
@Import(ApiSecurity.class)
public class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, SecurityErrors errors) throws Exception {
        return ApiSecurity.chain(http, errors, rules -> rules
                // 1. health and info for the gateway and the deploy check, prometheus for Prometheus; nothing else of actuator exists
                .requestMatchers(HttpMethod.GET, "/actuator/**").permitAll()
                // 2. the API contract
                .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                // 3. the locked actions: only a tutor confirms or completes
                .requestMatchers(HttpMethod.POST, "/api/v1/lessons/*/confirm", "/api/v1/lessons/*/complete")
                .hasRole(TUTOR)
                // 4. only a student books
                .requestMatchers(HttpMethod.POST, "/api/v1/lessons/book").hasRole(STUDENT)
                // 5. every other lesson call: any signed-in person
                .requestMatchers("/api/v1/lessons", "/api/v1/lessons/**").hasAnyRole(STUDENT, TUTOR)
                // 6. anything else is not this service's
                .anyRequest().denyAll());
    }
}

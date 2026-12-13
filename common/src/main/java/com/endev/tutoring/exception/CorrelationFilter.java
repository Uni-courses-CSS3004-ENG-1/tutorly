package com.endev.tutoring.exception;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

// Runs first, before Spring Security, so even a 401 carries this id. It picks one id per request,
// echoes it in the response header and puts it in MDC for everything that runs after it.
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Tomcat's /error dispatch (after a rejected URL) runs this filter a second time:
        // the response already carries the id chosen on the first pass, so keep that one.
        String chosen = response.getHeader(CorrelationId.HEADER);
        String id = chosen != null ? chosen : clean(request.getHeader(CorrelationId.HEADER));
        response.setHeader(CorrelationId.HEADER, id);
        MDC.put(CorrelationId.MDC_KEY, id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.clear();
        }
    }

    // also run on the error dispatch, so a 401 written there still has the id in MDC
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    // The caller's id when it is usable; otherwise one new UUID. A blank value, more than 64
    // characters, or any whitespace (a space, a line break that could forge a log line) is replaced.
    static String clean(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 64) {
            return UUID.randomUUID().toString();
        }
        if (raw.chars().anyMatch(Character::isWhitespace)) {
            return UUID.randomUUID().toString();
        }
        return raw;
    }
}

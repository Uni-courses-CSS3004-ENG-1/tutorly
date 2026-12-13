package com.endev.tutoring.exception;

import org.slf4j.MDC;

// The one reader of the request's correlation id. CorrelationFilter chose it before Spring Security
// and put it in MDC; the advice, the 401/403 handler, the outbound call and the log pattern all read it.
// Nothing here mints an id: "missing" would mean the filter did not run.
public final class CorrelationId {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    private CorrelationId() {
    }

    public static String current() {
        String id = MDC.get(MDC_KEY);
        return id == null || id.isBlank() ? "missing" : id;
    }
}

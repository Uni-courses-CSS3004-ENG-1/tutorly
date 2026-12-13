package com.endev.tutoring.exception;

import com.endev.tutoring.dto.ApiError;
import com.endev.tutoring.model.DownstreamRejected;
import com.endev.tutoring.model.DownstreamUnavailable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

// The two payment errors. They stay plain Java (no Spring import, see model/), so they are mapped here,
// before the common GlobalExceptionHandler, whose catch-all would otherwise answer 500.
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PaymentExceptionHandler {

    // The payment hold is required before CONFIRMED. It timed out or they answered 429/5xx:
    // the lesson did not move, and the caller may try again later.
    @ExceptionHandler(DownstreamUnavailable.class)
    ResponseEntity<ApiError> downstreamUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                .body(new ApiError("DOWNSTREAM", "downstream unavailable", CorrelationId.current()));
    }

    // They refused what we sent (4xx): the lesson did not move, and the same request will fail again.
    @ExceptionHandler(DownstreamRejected.class)
    ResponseEntity<ApiError> downstreamRejected() {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).contentType(MediaType.APPLICATION_JSON)
                .body(new ApiError("DOWNSTREAM_REJECTED", "downstream rejected the request", CorrelationId.current()));
    }
}

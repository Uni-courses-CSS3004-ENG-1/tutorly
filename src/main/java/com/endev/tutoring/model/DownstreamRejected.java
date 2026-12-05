package com.endev.tutoring.model;

// "We sent a bad request": the payment provider answered 4xx (other than 429).
// Asking again will not help, so it is a different type from DownstreamUnavailable. The advice makes it 422.
public class DownstreamRejected extends RuntimeException {

    public DownstreamRejected(String message) {
        super(message);
    }
}

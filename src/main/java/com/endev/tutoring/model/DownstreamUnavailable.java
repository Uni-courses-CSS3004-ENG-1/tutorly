package com.endev.tutoring.model;

// "Try later": the payment provider timed out, refused the connection, or answered 429 or 5xx.
// A plain unchecked exception with no Spring import; only the advice turns it into 503.
public class DownstreamUnavailable extends RuntimeException {

    public DownstreamUnavailable(String message) {
        super(message);
    }
}

package com.endev.tutoring.client;

import com.endev.tutoring.model.DownstreamRejected;
import com.endev.tutoring.model.DownstreamUnavailable;
import com.endev.tutoring.model.LessonId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

// The adapter behind PaymentPort. The hold is the one real call to another system:
// POST {app.downstream.base-url}/payments/holds, before the lesson becomes CONFIRMED.
// Spring's exceptions stop here: the service only ever sees the two domain exceptions.
@Component
public class HttpPaymentClient implements PaymentPort {

    static final String HOLDS = "/payments/holds";

    private static final Logger log = LoggerFactory.getLogger(HttpPaymentClient.class);

    private final RestClient provider;

    // the RestClient built by ClientConfig.downstream: base URL, both timeouts, correlation header
    public HttpPaymentClient(RestClient paymentProvider) {
        this.provider = paymentProvider;
    }

    // Attempted once. No retry loop: a second POST could hold the student's money twice.
    @Override
    public void hold(LessonId lesson) {
        try {
            provider.post()
                    .uri(HOLDS)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new HoldRequest(lesson.value()))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException answered) {
            // they answered, with a 4xx or 5xx
            throw failed(lesson, map(answered.getStatusCode().value()));
        } catch (ResourceAccessException noAnswer) {
            // timeout or connection refused: there is no status at all
            throw failed(lesson, new DownstreamUnavailable("downstream did not answer"));
        }
    }

    // Release and refund are not sent over HTTP: Lab 6 makes exactly one call to another system.
    @Override
    public void release(LessonId lesson) {
        log.info("payment release for {} (not sent: only the hold is a network call)", lesson.value());
    }

    @Override
    public void refund(LessonId lesson) {
        log.info("payment refund for {} (not sent: only the hold is a network call)", lesson.value());
    }

    // 429 and 5xx: they are busy or broken, try later. Any other 4xx: they refused what we sent.
    static RuntimeException map(int status) {
        if (status == 429 || status >= 500) {
            return new DownstreamUnavailable("downstream " + status);
        }
        return new DownstreamRejected("downstream " + status);
    }

    // The one log line of a failed call. The pattern in application.yaml adds correlationId=;
    // the line holds the business key and the reason, never the subject, a name or a token.
    private static RuntimeException failed(LessonId lesson, RuntimeException error) {
        log.info("payment hold for {} failed: {}", lesson.value(), error.getMessage());
        return error;
    }

    // what the provider receives: only the business key
    record HoldRequest(String lesson) {
    }
}

package com.endev.tutoring.client;

import com.endev.tutoring.model.LessonId;

// The payment provider, seen from the service. HttpPaymentClient is its adapter.
// hold may throw DownstreamUnavailable or DownstreamRejected; nothing else leaves it.
public interface PaymentPort {

    // the tutor accepted: take the student's payment and hold it
    void hold(LessonId lesson);

    // the lesson took place: pay the tutor, the platform keeps its commission
    void release(LessonId lesson);

    // called off after payment: give the held money back to the student
    void refund(LessonId lesson);
}

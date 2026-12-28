package com.codechallenge.submission.submission_service;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

@Component
record SubmissionMetrics(MeterRegistry registry) {
    void accepted(Duration duration) {
        registry.timer("cc.submission.accept").record(duration);
    }

    void published(Instant received, Instant published) {
        if (!published.isBefore(received)) {
            registry.timer("cc.submission.publish.delay").record(Duration.between(received, published));
        } else {
            registry.counter("cc.submission.clock.skew").increment();
        }
    }

    void completed(Instant received, Instant completed) {
        if (!completed.isBefore(received)) {
            registry.timer("cc.judging.end.to.end").record(Duration.between(received, completed));
        }
    }
}

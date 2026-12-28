package com.codechallenge.submission.submission_service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class SubmissionMetricsTest {
    @Test
    void publishDelayIsPartOfElapsedTimeAndRejectsClockSkew() {
        var registry = new SimpleMeterRegistry();
        try {
            var metrics = new SubmissionMetrics(registry);
            Instant received = Instant.EPOCH;
            metrics.accepted(Duration.ofMillis(15));
            metrics.published(received, received.plusMillis(45));
            metrics.published(received, received.minusMillis(1));
            metrics.completed(received, received.plusMillis(175));
            assertEquals(15, registry.timer("cc.submission.accept").totalTime(TimeUnit.MILLISECONDS));
            assertEquals(45, registry.timer("cc.submission.publish.delay").totalTime(TimeUnit.MILLISECONDS));
            assertEquals(1, registry.counter("cc.submission.clock.skew").count());
            assertEquals(175, registry.timer("cc.judging.end.to.end").totalTime(TimeUnit.MILLISECONDS));
        } finally {
            registry.close();
        }
    }
}

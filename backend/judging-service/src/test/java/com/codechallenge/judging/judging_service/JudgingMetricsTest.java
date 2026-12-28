package com.codechallenge.judging.judging_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.MockClock;
import io.micrometer.core.instrument.simple.SimpleConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class JudgingMetricsTest {
    private final MockClock clock = new MockClock();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry(SimpleConfig.DEFAULT, clock);
    private final JudgingMetrics metrics = new JudgingMetrics(meters);

    @Test
    void queueIncludesPublishDelay() {
        var t = Instant.EPOCH;
        metrics.received(t, t.plusMillis(40), t.plusMillis(125), true);
        assertThat(ms("queue.wait")).isEqualTo(125);
        assertThat(ms("delivery.wait")).isEqualTo(85);
        assertThat(meters.get("cc.judging.redelivery").counter().count()).isOne();
        metrics.received(t, t.plusMillis(40), t, false);
        assertThat(meters.get("cc.judging.clock.skew").counter().count()).isOne();
    }

    @Test
    void controlledWorkerFailureDoesNotLeakActiveGauge() {
        assertThatThrownBy(() -> metrics.execute(true, () -> {
                    metrics.measure(JudgingMetrics.Stage.SETUP, () -> clock.add(Duration.ofMillis(15)));
                    metrics.measure(JudgingMetrics.Stage.COMPILE, () -> clock.add(Duration.ofMillis(30)));
                    metrics.measure(JudgingMetrics.Stage.RUN, () -> {
                        metrics.measure(JudgingMetrics.Stage.TEST, () -> clock.add(Duration.ofMillis(90)));
                        metrics.cpu(Duration.ofMillis(50));
                        throw new IllegalStateException();
                    });
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(ms("compile")).isEqualTo(30);
        assertThat(ms("run")).isEqualTo(90);
        assertThat(meters.get("cc.judging.active").gauge().value()).isZero();
        assertThat(meters.get("cc.judging.retry").counter().count()).isOne();
    }

    private double ms(String stage) {
        return meters.get("cc.judging." + stage).timer().totalTime(TimeUnit.MILLISECONDS);
    }
}

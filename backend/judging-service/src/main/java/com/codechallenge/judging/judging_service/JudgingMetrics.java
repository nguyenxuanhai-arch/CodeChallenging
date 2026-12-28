package com.codechallenge.judging.judging_service;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

@Component
final class JudgingMetrics {
    private final MeterRegistry registry;
    private final AtomicInteger active = new AtomicInteger();

    JudgingMetrics(MeterRegistry registry) {
        this.registry = registry;
        registry.gauge("cc.judging.active", active);
    }

    void received(Instant accepted, Instant published, Instant started, boolean redelivery) {
        if (redelivery) registry.counter("cc.judging.redelivery").increment();
        if (published.isBefore(accepted) || started.isBefore(published)) {
            registry.counter("cc.judging.clock.skew").increment();
            return;
        }
        registry.timer("cc.judging.queue.wait").record(Duration.between(accepted, started));
        registry.timer("cc.judging.delivery.wait").record(Duration.between(published, started));
    }

    void execute(boolean retry, Runnable work) {
        if (retry) registry.counter("cc.judging.retry").increment();
        active.incrementAndGet();
        try {
            work.run();
        } finally {
            active.decrementAndGet();
        }
    }

    enum Stage {
        SETUP("sandbox.setup"),
        COMPILE("compile"),
        RUN("run"),
        TEST("test.execution");
        final String metric;

        Stage(String metric) {
            this.metric = "cc.judging." + metric;
        }
    }

    void measure(Stage stage, Runnable work) {
        registry.timer(stage.metric).record(work);
    }

    void cpu(Duration cpu) {
        if (!cpu.isNegative()) registry.summary("cc.judging.cpu.seconds").record(cpu.toNanos() / 1e9);
    }
}

package com.codechallenge.judging.judging_service.execution;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;

public final class Judge {
    public enum Scoring {
        ALL_OR_NOTHING,
        PARTIAL,
        SUBTASK
    }

    public enum Verdict {
        AC,
        WA,
        MLE,
        TLE,
        RE,
        CE,
        SYSTEM_ERROR,
        SKIPPED
    }

    public enum Cause {
        MEMORY,
        CPU,
        WALL,
        EXIT,
        OUTPUT,
        PROCESSES,
        FILES,
        INFRASTRUCTURE
    }

    public enum Preparation {
        READY,
        SOURCE_ERROR,
        FAILED
    }

    public record Limits(
            long cpuMicros,
            long wallMillis,
            long memoryBytes,
            int outputBytes,
            int processes,
            long tempBytes,
            int openFiles) {
        public Limits {
            if (cpuMicros <= 0
                    || wallMillis <= 0
                    || memoryBytes <= 0
                    || outputBytes <= 0
                    || processes <= 0
                    || tempBytes <= 0
                    || openFiles <= 0) throw new IllegalArgumentException("Invalid limits");
        }
    }

    public static final Limits RUN = new Limits(1_000_000, 5000, 256L << 20, 1 << 20, 64, 64L << 20, 128);
    public static final Limits PREPARE = new Limits(10_000_000, 15000, 512L << 20, 1 << 20, 64, 128L << 20, 128);

    public record Test(byte[] stdin, byte[] expected) {
        public Test {
            stdin = stdin.clone();
            expected = expected.clone();
        }

        @Override
        public byte[] stdin() {
            return stdin.clone();
        }

        @Override
        public byte[] expected() {
            return expected.clone();
        }
    }

    public record Group(BigDecimal points, List<Test> tests) {
        public Group {
            tests = List.copyOf(tests);
            if (points.signum() < 0 || tests.isEmpty()) throw new IllegalArgumentException("Invalid group");
        }
    }

    public record Plan(
            Scoring scoring,
            BigDecimal maximum,
            List<Group> groups,
            OutputRule rule,
            Limits limits,
            List<Boolean> mandatory) {
        public Plan(Scoring scoring, BigDecimal maximum, List<Group> groups, OutputRule rule, Limits limits) {
            this(
                    scoring,
                    maximum,
                    groups,
                    rule,
                    limits,
                    java.util.Collections.nCopies(
                            groups.stream().mapToInt(g -> g.tests.size()).sum(), true));
        }

        public Plan {
            groups = List.copyOf(groups);
            mandatory = List.copyOf(mandatory);
            if (mandatory.size()
                            != groups.stream().mapToInt(g -> g.tests.size()).sum()
                    || !mandatory.contains(true)) throw new IllegalArgumentException("Invalid mandatory tests");
            Objects.requireNonNull(scoring);
            Objects.requireNonNull(rule);
            Objects.requireNonNull(limits);
            if (groups.isEmpty()
                    || maximum.signum() <= 0
                    || (scoring == Scoring.SUBTASK
                            && groups.stream()
                                            .map(Group::points)
                                            .reduce(BigDecimal.ZERO, BigDecimal::add)
                                            .compareTo(maximum)
                                    != 0)) throw new IllegalArgumentException("Invalid scoring plan");
        }

        int count() {
            return groups.stream().mapToInt(g -> g.tests.size()).sum();
        }

        public long budgetMillis() {
            return Math.addExact(30_000L, Math.multiplyExact((long) count(), limits.wallMillis));
        }

        public long leaseMillis() {
            return Math.addExact(budgetMillis(), 30_000L);
        }
    }
    // Only simultaneous first signals belong in this set. Unknown termination is infrastructure failure.
    public record Measurement(
            long cpuMicros, long wallMillis, long peakBytes, long outputBytes, Set<Cause> firstSignals) {
        public Measurement {
            firstSignals = Set.copyOf(firstSignals);
        }
    }

    public record Run(byte[] stdout, Measurement measurement) {}

    public record Outcome(Verdict verdict, Measurement measurement) {}
    // Exact fraction: preserve the raw score for comparisons, even for 1/3.
    public record Score(BigDecimal numerator, int denominator) {}

    public record Result(Verdict verdict, Score score, List<Outcome> tests, long maxCpuMicros, long peakBytes) {}

    // One pinned source/runtime per attempt. Each run must use a fresh box and verify cleanup before returning.
    public interface Sandbox extends AutoCloseable {
        Preparation prepare(Limits limits) throws IOException;

        Run run(byte[] stdin, Limits limits) throws IOException;

        @Override
        void close() throws IOException;

        void quarantine();
    }

    public Result execute(Plan plan, Sandbox sandbox, LongSupplier remainingLeaseMillis) {
        var outcomes = new ArrayList<Outcome>();
        long start = System.nanoTime();
        Verdict verdict = Verdict.SYSTEM_ERROR;
        try (sandbox) {
            verdict = attempt(plan, sandbox, remainingLeaseMillis, start, outcomes);
        } catch (IOException | RuntimeException failure) {
            sandbox.quarantine();
            verdict = Verdict.SYSTEM_ERROR;
        }
        try {
            requireTime(plan, start, remainingLeaseMillis, 0);
        } catch (RuntimeException expired) {
            verdict = Verdict.SYSTEM_ERROR;
        }
        int count = plan.count();
        while (outcomes.size() < count) outcomes.add(new Outcome(Verdict.SKIPPED, null));
        var measured = outcomes.stream()
                .map(Outcome::measurement)
                .filter(Objects::nonNull)
                .toList();
        return new Result(
                verdict,
                score(plan, verdict, outcomes),
                List.copyOf(outcomes),
                measured.stream().mapToLong(Measurement::cpuMicros).max().orElse(0),
                measured.stream().mapToLong(Measurement::peakBytes).max().orElse(0));
    }

    private static Verdict attempt(
            Plan plan, Sandbox sandbox, LongSupplier remainingLeaseMillis, long start, List<Outcome> outcomes) {
        try {
            if (plan.rule.mode() == OutputRule.Mode.NUMERIC) {
                for (Group group : plan.groups)
                    for (Test test : group.tests) plan.rule.matches(test.expected, test.expected);
            }
            requireTime(plan, start, remainingLeaseMillis, PREPARE.wallMillis);
            return switch (sandbox.prepare(PREPARE)) {
                case SOURCE_ERROR -> Verdict.CE;
                case FAILED -> Verdict.SYSTEM_ERROR;
                case READY -> evaluate(plan, sandbox, remainingLeaseMillis, start, outcomes);
            };
        } catch (IOException | RuntimeException failure) {
            return Verdict.SYSTEM_ERROR;
        }
    }

    private static void requireTime(Plan plan, long start, LongSupplier remaining, long needed) {
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        if (plan.budgetMillis() - elapsed < needed || remaining.getAsLong() < Math.addExact(30_000L, needed))
            throw new IllegalStateException("Attempt time exhausted");
    }

    private static Verdict evaluate(Plan plan, Sandbox sandbox, LongSupplier time, long start, List<Outcome> outcomes)
            throws IOException {
        Verdict first = Verdict.AC;
        for (Group group : plan.groups) {
            boolean failed = false;
            for (Test test : group.tests) {
                if (failed && plan.scoring == Scoring.SUBTASK) {
                    outcomes.add(new Outcome(Verdict.SKIPPED, null));
                    continue;
                }
                requireTime(plan, start, time, plan.limits.wallMillis);
                Run run = sandbox.run(test.stdin(), plan.limits);
                Verdict current = classify(run, plan.limits, plan.rule, test.expected);
                boolean required = plan.scoring != Scoring.PARTIAL || plan.mandatory.get(outcomes.size());
                outcomes.add(new Outcome(current, run.measurement));
                if (current == Verdict.SYSTEM_ERROR) return current;
                if (required && current != Verdict.AC) {
                    if (first == Verdict.AC) first = current;
                    if (plan.scoring == Scoring.ALL_OR_NOTHING) return first;
                    failed = true;
                }
            }
        }
        return first;
    }

    static Verdict classify(Run run, Limits limits, OutputRule rule, byte[] expected) {
        Measurement m = run.measurement;
        if (m == null
                || m.cpuMicros < 0
                || m.wallMillis < 0
                || m.peakBytes < 0
                || m.outputBytes < 0
                || m.firstSignals.contains(Cause.INFRASTRUCTURE)) return Verdict.SYSTEM_ERROR;
        Set<Cause> causes = m.firstSignals;
        if (causes.contains(Cause.MEMORY)) return Verdict.MLE;
        if (causes.contains(Cause.CPU) || causes.contains(Cause.WALL)) return Verdict.TLE;
        if (!causes.isEmpty()) return Verdict.RE;
        if (m.peakBytes > limits.memoryBytes) return Verdict.MLE;
        if (m.cpuMicros > limits.cpuMicros || m.wallMillis > limits.wallMillis) return Verdict.TLE;
        if (m.outputBytes > limits.outputBytes) return Verdict.RE;
        if (run.stdout == null || m.outputBytes < run.stdout.length) return Verdict.SYSTEM_ERROR;
        return rule.matches(expected, run.stdout) ? Verdict.AC : Verdict.WA;
    }

    private static Score score(Plan plan, Verdict verdict, List<Outcome> tests) {
        if (verdict == Verdict.SYSTEM_ERROR) return null;
        if (verdict == Verdict.CE) return new Score(BigDecimal.ZERO, 1);
        if (plan.scoring == Scoring.ALL_OR_NOTHING)
            return new Score(verdict == Verdict.AC ? plan.maximum : BigDecimal.ZERO, 1);
        if (plan.scoring == Scoring.PARTIAL) {
            int passed = 0;
            int required = 0;
            for (int i = 0; i < tests.size(); i++) {
                if (!plan.mandatory.get(i)) continue;
                required++;
                if (tests.get(i).verdict == Verdict.AC) passed++;
            }
            return new Score(plan.maximum.multiply(BigDecimal.valueOf(passed)), required);
        }
        BigDecimal total = BigDecimal.ZERO;
        int offset = 0;
        for (Group group : plan.groups) {
            int end = offset + group.tests.size();
            if (tests.subList(offset, end).stream().allMatch(t -> t.verdict == Verdict.AC))
                total = total.add(group.points);
            offset = end;
        }
        return new Score(total, 1);
    }
}

package com.codechallenge.judging.judging_service.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.codechallenge.judging.judging_service.execution.Judge.Cause;
import com.codechallenge.judging.judging_service.execution.Judge.Group;
import com.codechallenge.judging.judging_service.execution.Judge.Limits;
import com.codechallenge.judging.judging_service.execution.Judge.Measurement;
import com.codechallenge.judging.judging_service.execution.Judge.Plan;
import com.codechallenge.judging.judging_service.execution.Judge.Preparation;
import com.codechallenge.judging.judging_service.execution.Judge.Run;
import com.codechallenge.judging.judging_service.execution.Judge.Scoring;
import com.codechallenge.judging.judging_service.execution.Judge.Verdict;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JudgeTest {
    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static final BigDecimal EPS = new BigDecimal("0.000001");
    private static final OutputRule NUMERIC = new OutputRule(OutputRule.Mode.NUMERIC, Set.of(2), EPS, EPS);
    private static final Judge.Test CASE = new Judge.Test(bytes("input"), bytes("yes"));
    private static final Limits LIMITS = Judge.RUN;
    private static final Run OK = run("yes");
    private static final Run BAD = run("no");

    @Test
    void exactOnlyNormalizesCrLf() {
        assertTrue(OutputRule.EXACT.matches(bytes("a\r\n"), bytes("a\n")));
        assertFalse(OutputRule.EXACT.matches(bytes("a\n"), bytes("a")));
        assertFalse(OutputRule.EXACT.matches(bytes("a "), bytes("a")));
        assertFalse(OutputRule.EXACT.matches(new byte[] {-1}, new byte[] {-2}));
        assertFalse(OutputRule.EXACT.matches(bytes("\r"), bytes("\n")));
    }

    @Test
    void tokenUsesAsciiOnly() {
        assertTrue(OutputRule.TOKEN.matches(bytes("a b"), bytes("\fa \t\r\n\013b ")));
        assertTrue(OutputRule.TOKEN.matches(bytes(""), bytes("  ")));
        for (String wrong : List.of("a", "a b c", "b a", "A b", "a\u00a0b", "ab"))
            assertFalse(OutputRule.TOKEN.matches(bytes("a b"), bytes(wrong)));
        assertFalse(OutputRule.TOKEN.matches(bytes("1"), bytes("1.0")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"NaN", "-Infinity", "0,1", "1e999999999", "0.0000011", "0 extra", ""})
    void invalidOrOutOfRange(String token) {
        assertFalse(NUMERIC.matches(bytes("x 0"), bytes("x " + token)));
    }

    @Test
    void toleranceIsInclusiveAndRelativeToReference() {
        assertTrue(NUMERIC.matches(bytes("x 0"), bytes("x -1e-6")));
        assertTrue(NUMERIC.matches(bytes("x -100"), bytes("x -100.0001")));
        assertFalse(NUMERIC.matches(bytes("x 100"), bytes("x 100.00010000001")));
        assertFalse(NUMERIC.matches(bytes("1 0"), bytes("1.0 0")));
        assertThrows(IllegalArgumentException.class, () -> NUMERIC.matches(bytes("x NaN"), bytes("wrong")));
        assertThrows(IllegalArgumentException.class, () -> NUMERIC.matches(bytes("x"), bytes("x")));
    }

    private static Run run(String text, Cause... signals) {
        return new Run(bytes(text), new Measurement(1, 1, 1, text.length(), Set.of(signals)));
    }

    private static Verdict classify(long cpu, long wall, long ram, long output) {
        return Judge.classify(
                new Run(bytes("yes"), new Measurement(cpu, wall, ram, output, Set.of())),
                LIMITS,
                OutputRule.TOKEN,
                bytes("yes"));
    }

    @Test
    void rawThresholdsAndCombinedOutput() {
        assertEquals(Verdict.AC, classify(1_000_000, 5000, 256L << 20, 1 << 20));
        assertEquals(Verdict.MLE, classify(1, 1, (256L << 20) + 1, 3));
        assertEquals(Verdict.TLE, classify(1_000_001, 1, 1, 3));
        assertEquals(Verdict.TLE, classify(1, 5001, 1, 3));
        assertEquals(Verdict.RE, classify(1, 1, 1, (1 << 20) + 1));
        assertEquals(Verdict.SYSTEM_ERROR, classify(-1, 1, 1, 3));
        assertEquals(Verdict.SYSTEM_ERROR, classify(1, 1, 1, 2));
    }

    @Test
    void signalPrecedence() {
        assertEquals(
                Verdict.MLE,
                judge(Scoring.ALL_OR_NOTHING, run("", Cause.WALL, Cause.EXIT, Cause.MEMORY))
                        .verdict());
        assertEquals(
                Verdict.TLE,
                judge(Scoring.ALL_OR_NOTHING, run("", Cause.CPU, Cause.EXIT)).verdict());
        for (Cause c : List.of(Cause.FILES, Cause.PROCESSES, Cause.OUTPUT, Cause.EXIT))
            assertEquals(Verdict.RE, judge(Scoring.ALL_OR_NOTHING, run("", c)).verdict());
        assertEquals(
                Verdict.SYSTEM_ERROR,
                judge(Scoring.ALL_OR_NOTHING, run("", Cause.INFRASTRUCTURE, Cause.MEMORY))
                        .verdict());
    }

    private static Plan plan(Scoring mode) {
        return new Plan(
                mode,
                BigDecimal.TEN,
                List.of(
                        new Group(BigDecimal.valueOf(6), List.of(CASE, CASE)),
                        new Group(BigDecimal.valueOf(4), List.of(CASE))),
                OutputRule.TOKEN,
                LIMITS);
    }

    private static Judge.Result judge(Scoring mode, Run... results) {
        var fake = new Fake(results);
        var result = new Judge().execute(plan(mode), fake, () -> 120000);
        assertTrue(fake.closed);
        assertFalse(fake.quarantined);
        assertEquals(results.length, fake.index);
        return result;
    }

    @Test
    void stopAtFirstFailure() {
        var result = judge(Scoring.ALL_OR_NOTHING, BAD);
        assertEquals(Verdict.WA, result.verdict());
        assertEquals(BigDecimal.ZERO, result.score().numerator());
        assertEquals(Verdict.SKIPPED, result.tests().getLast().verdict());
    }

    @Test
    void partialPreservesExactFractionAndFirstError() {
        var result = judge(Scoring.PARTIAL, BAD, run("", Cause.CPU), OK);
        assertEquals(Verdict.WA, result.verdict());
        assertEquals(new Judge.Score(BigDecimal.TEN, 3), result.score());
    }

    @Test
    void failedGroupDoesNotSkipNextGroup() {
        var result = judge(Scoring.SUBTASK, run("", Cause.WALL), OK);
        assertEquals(Verdict.TLE, result.verdict());
        assertEquals(Verdict.SKIPPED, result.tests().get(1).verdict());
        assertEquals(BigDecimal.valueOf(4), result.score().numerator());
        assertEquals(Verdict.AC, judge(Scoring.SUBTASK, OK, OK, OK).verdict());
    }

    @Test
    void missingMonitorDiscardsPartialCredit() {
        var result = judge(Scoring.PARTIAL, OK, new Run(null, null));
        assertEquals(Verdict.SYSTEM_ERROR, result.verdict());
        assertNull(result.score());
    }

    @Test
    void prepareFailureAndCleanupFailure() {
        var fake = new Fake();
        fake.preparation = Preparation.SOURCE_ERROR;
        var result = new Judge().execute(plan(Scoring.PARTIAL), fake, () -> 90000);
        assertEquals(Verdict.CE, result.verdict());
        assertEquals(BigDecimal.ZERO, result.score().numerator());
        assertTrue(fake.closed);
        fake.failCleanup = true;
        assertNull(new Judge().execute(plan(Scoring.PARTIAL), fake, () -> 90000).score());
        assertTrue(fake.quarantined);
    }

    @Test
    void leaseExpiresDuringExecution() {
        var group = new Group(BigDecimal.TEN, Collections.nCopies(20, CASE));
        var plan = new Plan(Scoring.PARTIAL, BigDecimal.TEN, List.of(group), OutputRule.TOKEN, LIMITS);
        assertEquals(130000, plan.budgetMillis());
        assertEquals(160000, plan.leaseMillis());
        var fake = new Fake(OK);
        var result = new Judge().execute(plan, fake, () -> fake.index == 0 ? 160000 : 30001);
        assertEquals(Verdict.SYSTEM_ERROR, result.verdict());
        assertNull(result.score());
        assertTrue(fake.closed);
        assertEquals(1, fake.index);
    }

    private static final class Fake implements Judge.Sandbox {
        private final Run[] results;
        int index;
        boolean closed, quarantined, failCleanup;
        Preparation preparation = Preparation.READY;

        Fake(Run... results) {
            this.results = results;
        }

        public Preparation prepare(Limits limits) {
            return preparation;
        }

        public Run run(byte[] stdin, Limits limits) {
            return results[index++];
        }

        public void close() throws IOException {
            closed = true;
            if (failCleanup) throw new IOException("cleanup");
        }

        public void quarantine() {
            quarantined = true;
        }
    }
}

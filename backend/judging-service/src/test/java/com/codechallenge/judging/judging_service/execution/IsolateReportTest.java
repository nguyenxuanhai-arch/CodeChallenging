package com.codechallenge.judging.judging_service.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class IsolateReportTest {
    @Test
    void outputInterruptRequiresMeasuredOverflow() {
        var report = List.of("time:0.011", "time-wall:0.018", "cg-mem:2456", "status:SG", "exitsig:15");
        assertEquals(
                Set.of(Judge.Cause.OUTPUT),
                IsolateReport.parse(report, 1, 1048577, Judge.RUN).firstSignals());
        assertEquals(
                Set.of(Judge.Cause.INFRASTRUCTURE),
                IsolateReport.parse(report, 1, 1048576, Judge.RUN).firstSignals());
    }

    private Judge.Measurement parse(String status, int exit) {
        return IsolateReport.parse(
                ("time:0.123\ntime-wall:0.500\ncg-mem:1024\n" + status).lines().toList(), exit, 16, Judge.RUN);
    }

    @Test
    void usesCgroupInsteadOfProcessRss() {
        var measured = parse("max-rss:12\nexitcode:0", 0);
        assertEquals(new Judge.Measurement(123000, 500, 1048576, 16, Set.of()), measured);
    }

    @Test
    void rejectsMissingAndConflictingMeasurements() {
        assertThrows(IllegalArgumentException.class, () -> parse("cg-mem:222\nexitcode:0", 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> IsolateReport.parse(List.of("exitcode:0", "max-rss:42"), 0, 0, Judge.RUN));
    }

    @Test
    void signalAloneDoesNotProveOutOfMemory() {
        assertEquals(
                Set.of(Judge.Cause.INFRASTRUCTURE),
                parse("status:SG\nexitsig:9", 1).firstSignals());
        assertEquals(
                Set.of(Judge.Cause.MEMORY),
                parse("status:SG\nexitsig:9\ncg-oom-killed:1", 1).firstSignals());
        assertEquals(
                Set.of(Judge.Cause.INFRASTRUCTURE),
                parse("status:XX\nexitcode:1", 2).firstSignals());
        assertEquals(Set.of(Judge.Cause.EXIT), parse("status:RE\nexitcode:7", 1).firstSignals());
    }

    @Test
    void timeoutNeedsConsistentEvidence() {
        assertEquals(Set.of(Judge.Cause.INFRASTRUCTURE), parse("status:TO", 1).firstSignals());
        assertEquals(
                Set.of(Judge.Cause.WALL),
                IsolateReport.parse(List.of("time:0.020", "time-wall:5.005", "cg-mem:2", "status:TO"), 1, 0, Judge.RUN)
                        .firstSignals());
    }

    @Test
    void distinguishesClosedInputFromOtherWriteFailures() {
        assertTrue(IsolateSandbox.closedInputPipe(new java.io.IOException("Broken pipe")));
        assertTrue(IsolateSandbox.closedInputPipe(new java.io.IOException("Stream closed")));
        assertFalse(IsolateSandbox.closedInputPipe(new java.io.IOException("Input/output error")));
        assertFalse(IsolateSandbox.closedInputPipe(new java.io.IOException()));
    }

    @Test
    void classifiesOnlySourceBoundPythonDiagnostics() {
        assertTrue(
                IsolateSandbox.sourceDiagnostic(
                        "main.py",
                        """
              File "/work/main.py", line 1
                if True
                       ^
            SyntaxError: expected ':'
            """));
        assertTrue(IsolateSandbox.sourceDiagnostic(
                "main.py", "Sorry: IndentationError: expected an indented block (main.py, line 2)"));
        assertTrue(IsolateSandbox.sourceDiagnostic(
                "main.py", "Sorry: TabError: inconsistent use of tabs and spaces in indentation (main.py, line 3)"));
        assertFalse(IsolateSandbox.sourceDiagnostic(
                "main.py", "Sorry: IndentationError: invalid compiler library (py_compile.py, line 2)"));
        assertFalse(IsolateSandbox.sourceDiagnostic(
                "main.py", "/usr/bin/python3.12: No module named py_compile while compiling main.py"));
        assertFalse(
                IsolateSandbox.sourceDiagnostic(
                        "main.py",
                        """
              File "/opt/compiler.py", line 2
                main.py
            SyntaxError: internal compiler failure
            """));
    }
}

package com.codechallenge.judging.judging_service.execution;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class IsolateReport {
    private IsolateReport() {}

    static Judge.Measurement parse(List<String> lines, int exit, long output, Judge.Limits limits) {
        Map<String, String> fields = new HashMap<>();
        for (String line : lines) {
            int colon = line.indexOf(':');
            if (colon < 1 || fields.putIfAbsent(line.substring(0, colon), line.substring(colon + 1)) != null)
                throw new IllegalArgumentException("Invalid Isolate report");
        }
        long cpu = scaled(fields, "time", 6);
        long wall = scaled(fields, "time-wall", 3);
        long ram = Math.multiplyExact(scaled(fields, "cg-mem", 0), 1024);
        String status = fields.getOrDefault("status", "");
        Set<Judge.Cause> causes;
        if (exit == 0
                && status.isEmpty()
                && "0".equals(fields.get("exitcode"))
                && !fields.containsKey("killed")
                && !fields.containsKey("exitsig")
                && !fields.containsKey("cg-oom-killed")) {
            causes = output > limits.outputBytes() ? Set.of(Judge.Cause.OUTPUT) : Set.of();
        } else if (exit != 1 || !Set.of("TO", "RE", "SG").contains(status)) {
            causes = Set.of(Judge.Cause.INFRASTRUCTURE);
        } else if ("1".equals(fields.get("cg-oom-killed"))) {
            causes = Set.of(Judge.Cause.MEMORY);
        } else if (status.equals("TO")) {
            if (cpu >= limits.cpuMicros()) causes = Set.of(Judge.Cause.CPU);
            else if (wall >= limits.wallMillis()) causes = Set.of(Judge.Cause.WALL);
            else causes = Set.of(Judge.Cause.INFRASTRUCTURE);
        } else if (output > limits.outputBytes() && status.equals("SG") && "15".equals(fields.get("exitsig"))) {
            causes = Set.of(Judge.Cause.OUTPUT);
        } else if (status.equals("RE") && scaled(fields, "exitcode", 0) > 0) {
            causes = Set.of(Judge.Cause.EXIT);
        } else if (status.equals("SG")
                && Set.of("4", "6", "7", "8", "11", "13", "25").contains(fields.getOrDefault("exitsig", ""))) {
            causes = Set.of("25".equals(fields.get("exitsig")) ? Judge.Cause.FILES : Judge.Cause.EXIT);
        } else {
            // For example SIGKILL alone cannot distinguish an OOM from a host failure.
            causes = Set.of(Judge.Cause.INFRASTRUCTURE);
        }
        return new Judge.Measurement(cpu, wall, ram, output, causes);
    }

    private static long scaled(Map<String, String> fields, String key, int decimals) {
        String raw = fields.get(key);
        if (raw == null || !raw.matches("[0-9]{1,16}(?:\\.[0-9]{1,6})?"))
            throw new IllegalArgumentException("Missing or invalid " + key);
        return new BigDecimal(raw).movePointRight(decimals).longValueExact();
    }
}

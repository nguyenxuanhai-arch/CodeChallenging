package com.codechallenge.judging.judging_service.execution;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

// Standalone Linux probe. Only use the reserved fixture slot with the documented Isolate UID mapping.
final class SlotRecoveryProbe {
    private static final Path ROOT = Path.of("/opt/cc77/slots");
    private static final Path SLOT = ROOT.resolve("slot-0");

    private SlotRecoveryProbe() {}

    private static void expectRefusal(UUID attempt, int uid) throws IOException {
        try {
            IsolateSandbox.recover(ROOT, 0, attempt, uid);
            throw new AssertionError("Recovered a protected slot");
        } catch (IOException expected) {
            if (!Files.exists(SLOT.resolve("attempt"))) throw expected;
        }
    }

    public static void main(String[] args) throws Exception {
        UUID attempt = UUID.fromString(args[0]);
        if (args.length == 2) {
            expectRefusal(attempt, 60000);
            return;
        }
        var profile = new IsolateSandbox.Profile(
                Path.of("/opt/cc77", args[2]), "main.py", List.of("python3"), List.of("python3"));
        if ("recover".equals(args[1])) {
            expectRefusal(UUID.randomUUID(), 60000);
            expectRefusal(attempt, ((Number) Files.getAttribute(Path.of("/proc/self"), "unix:uid")).intValue());
            IsolateSandbox.recover(ROOT, 0, attempt, 60000);
        }
        try (var box = new IsolateSandbox(ROOT, 0, attempt, profile, new byte[0])) {
            expectRefusal(attempt, 60000);
            var child = new ProcessBuilder(
                            "java",
                            "-cp",
                            System.getProperty("java.class.path"),
                            SlotRecoveryProbe.class.getName(),
                            args[0],
                            "check")
                    .inheritIO()
                    .start();
            if (!child.waitFor(10, TimeUnit.SECONDS) || child.exitValue() != 0)
                throw new AssertionError("Concurrent recovery failed");
        }
        if (!Files.notExists(SLOT)) throw new AssertionError("Slot still present");
    }
}

package com.codechallenge.judging.judging_service.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// Docker Desktop smoke only. No production adapter, user source, Docker socket mount or hidden data.
class DockerFixtureIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path RESOURCES = Path.of(System.getProperty("cc76.service", "."), "src");
    private static final String CONFIG = "35dd2fe1a179e9e153eaf7501b38ec532fc8f49cb284451cb42bff2a7bf35d44";
    private static final String FIXTURES = "24df7654a16c5dd89f6dd8a3876daa5ad4fac4a825a1d97d1c7ca0e969471409";

    private static JsonNode read(String path, String digest) throws Exception {
        byte[] data =
                Files.readString(RESOURCES.resolve(path)).replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
        assertEquals(
                digest,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)));
        return JSON.readTree(data);
    }

    @ParameterizedTest
    @ValueSource(strings = {"C", "CPP", "JAVA", "PYTHON"})
    void freshBoxesFromOneBuild(String language) throws Exception {
        JsonNode profile =
                read("main/resources/runtimes.json", CONFIG).path("profiles").required(language);
        JsonNode cases = read("test/resources/runtime-cases.json", FIXTURES).required(language);
        String image = read(
                        "main/resources/runtime-lock.json",
                        "eaf3897ad2fa2339b63a1379df5b31c2c6a3bb2935fbe295689426b609169691")
                .required("runtimeArtifacts")
                .required(language)
                .asText();
        assertTrue(image.matches("sha256:[a-f0-9]{64}"));
        var group = new Judge.Group(
                BigDecimal.TEN,
                List.of(
                        new Judge.Test("2 3\n".getBytes(), "5".getBytes()),
                        new Judge.Test("1 2\n".getBytes(), "4".getBytes())));
        var plan = new Judge.Plan(Judge.Scoring.PARTIAL, BigDecimal.TEN, List.of(group), OutputRule.TOKEN, Judge.RUN);
        String source = cases.required("AC").asText();
        Judge.Sandbox box;
        if (System.getProperty("cc77.isolateRoot") != null) {
            Path root = Path.of(System.getProperty("cc77.isolateRoot"));
            var runtime = new IsolateSandbox.Profile(
                    root.resolve(image.substring(7)),
                    profile.required("source").asText(),
                    profile.required("prepare")
                            .valueStream()
                            .map(JsonNode::asText)
                            .toList(),
                    profile.required("run").valueStream().map(JsonNode::asText).toList());
            verifyIsolateCases(root.resolve("slots"), runtime, cases);
            if (language.equals("PYTHON")) verifyPythonRegressions(root.resolve("slots"), runtime);
            box = new IsolateSandbox(
                    root.resolve("slots"), 0, UUID.randomUUID(), runtime, source.getBytes(StandardCharsets.UTF_8));
        } else {
            box = new DockerBox(profile, image, source);
        }
        var result = new Judge().execute(plan, box, () -> 120000L);
        assertEquals(Judge.Verdict.WA, result.verdict(), result.toString());
        assertEquals(Judge.Verdict.AC, result.tests().getFirst().verdict());
        assertEquals(new Judge.Score(BigDecimal.TEN, 2), result.score());
        // Isolate reports milliseconds. Both tiny sums may finish below its resolution.
        assertTrue(result.maxCpuMicros() >= 0 && result.peakBytes() > 0, result.toString());
        if (box instanceof DockerBox docker) {
            assertTrue(result.maxCpuMicros() > 0);
            assertTrue(Files.notExists(docker.work));
        }
        System.out.println(language + " " + result);
    }

    private static void verifyIsolateCases(Path slots, IsolateSandbox.Profile runtime, JsonNode cases)
            throws IOException {
        var sample = new Judge.Test("2 3\n".getBytes(StandardCharsets.UTF_8), "5".getBytes(StandardCharsets.UTF_8));
        var group = new Judge.Group(BigDecimal.TEN, List.of(sample));
        var plan = new Judge.Plan(
                Judge.Scoring.ALL_OR_NOTHING, BigDecimal.TEN, List.of(group), OutputRule.TOKEN, Judge.RUN);
        for (String kind : List.of("AC", "WA", "CE", "RE", "TLE", "OUTPUT", "MEMORY")) {
            var expected =
                    switch (kind) {
                        case "OUTPUT" -> Judge.Verdict.RE;
                        case "MEMORY" -> Judge.Verdict.MLE;
                        default -> Judge.Verdict.valueOf(kind);
                    };
            var source = cases.required(kind).asText().getBytes(StandardCharsets.UTF_8);
            var sandbox = new IsolateSandbox(slots, 0, UUID.randomUUID(), runtime, source);
            var result = new Judge().execute(plan, sandbox, plan::leaseMillis);
            assertEquals(expected, result.verdict(), kind + " " + result);
            if (expected == Judge.Verdict.TLE) {
                assertTrue(result.maxCpuMicros() >= Judge.RUN.cpuMicros(), result.toString());
            }
            assertTrue(Files.notExists(slots.resolve("slot-0")));
        }
    }

    private static void verifyPythonRegressions(Path slots, IsolateSandbox.Profile runtime) throws IOException {
        String large = "x".repeat(256 * 1024);
        assertPythonVerdict(
                "unread stdin with correct output", slots, runtime, "print(5)\n", large, "5", Judge.Verdict.AC);
        assertPythonVerdict(
                "unread stdin with wrong output", slots, runtime, "print(5)\n", large, "6", Judge.Verdict.WA);
        assertPythonVerdict("invalid indentation", slots, runtime, "if True:\nprint(5)\n", "", "5", Judge.Verdict.CE);
        assertPythonVerdict(
                "mixed tabs and spaces",
                slots,
                runtime,
                "if True:\n\tprint(5)\n        print(6)\n",
                "",
                "5",
                Judge.Verdict.CE);
        var broken = new IsolateSandbox.Profile(
                runtime.runtimeRoot(),
                runtime.sourceFile(),
                List.of("python3.12", "-I", "-m", "cc77_fixture_missing_module", "/work/main.py"),
                runtime.execute());
        assertPythonVerdict(
                "missing compiler module", slots, broken, "print(5)\n", "", "5", Judge.Verdict.SYSTEM_ERROR);
    }

    private static void assertPythonVerdict(
            String name,
            Path slots,
            IsolateSandbox.Profile runtime,
            String source,
            String stdin,
            String expected,
            Judge.Verdict verdict)
            throws IOException {
        var test = new Judge.Test(stdin.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
        var group = new Judge.Group(BigDecimal.ONE, List.of(test));
        var plan = new Judge.Plan(
                Judge.Scoring.ALL_OR_NOTHING, BigDecimal.ONE, List.of(group), OutputRule.TOKEN, Judge.RUN);
        var box = new IsolateSandbox(slots, 0, UUID.randomUUID(), runtime, source.getBytes(StandardCharsets.UTF_8));
        var result = new Judge().execute(plan, box, plan::leaseMillis);
        assertEquals(verdict, result.verdict(), name);
        assertTrue(Files.notExists(slots.resolve("slot-0")), name);
        System.out.println("CC-77 Python 3.12: " + name + " -> " + result.verdict());
    }

    private static final class DockerBox implements Judge.Sandbox {
        private final JsonNode profile;
        private final String image;
        private final String source;
        private final Path work;
        private final String name = "cc77-" + UUID.randomUUID();
        private boolean active;

        DockerBox(JsonNode profile, String image, String source) throws IOException {
            this.profile = profile;
            this.image = image;
            this.source = source;
            work = Files.createTempDirectory(Path.of("target").toAbsolutePath(), "cc77-");
        }

        @Override
        public Judge.Preparation prepare(Judge.Limits limits) throws IOException {
            Files.writeString(work.resolve(profile.required("source").asText()), source);
            invoke("prepare", new byte[0], limits);
            return Judge.Preparation.READY;
        }

        @Override
        public Judge.Run run(byte[] stdin, Judge.Limits limits) throws IOException {
            return invoke("run", stdin, limits);
        }

        private Judge.Run invoke(String phase, byte[] input, Judge.Limits limits) throws IOException {
            String mount = "type=bind,source=" + work + ",target=/work" + (phase.equals("run") ? ",readonly" : "");
            var command = new ArrayList<>(List.of(
                    "docker",
                    "run",
                    "--rm",
                    "--pull=never",
                    "--name",
                    name,
                    "-i",
                    "--network=none",
                    "--read-only",
                    "--cap-drop=ALL",
                    "--security-opt=no-new-privileges",
                    "--user=65534:65534",
                    "--cpus=1",
                    "--pids-limit=" + limits.processes(),
                    "--memory=" + limits.memoryBytes(),
                    "--memory-swap=" + limits.memoryBytes(),
                    "--ulimit",
                    "nofile=" + limits.openFiles() + ":" + limits.openFiles(),
                    "--tmpfs",
                    "/tmp:rw,nosuid,nodev,size=" + limits.tempBytes(),
                    "--mount",
                    mount,
                    image,
                    "sh",
                    "-ec",
                    """
                cd /sys/fs/cgroup
                test $(cat memory.max) = $1
                test $(cat pids.max) = $2
                test $(ulimit -n) = $3
                test ! -e /sys/class/net/eth0
                shift 3
                cd /work
                start=$(date +%s%N)
                $@
                end=$(date +%s%N)
                read label cpu rest < /sys/fs/cgroup/cpu.stat
                test $label = usage_usec
                echo CC77 $cpu $((end-start)) $(cat /sys/fs/cgroup/memory.peak) >&2
                """,
                    "cc77",
                    Long.toString(limits.memoryBytes()),
                    Integer.toString(limits.processes()),
                    Integer.toString(limits.openFiles()),
                    "timeout",
                    "-k",
                    "1",
                    Long.toString(limits.wallMillis() / 1000)));
            profile.required(phase).forEach(arg -> command.add(arg.asText()));
            Process process = new ProcessBuilder(command).start();
            active = true;
            try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var stdout = threads.submit(() -> readBounded(process.getInputStream(), limits.outputBytes()));
                var stderr = threads.submit(() -> readBounded(process.getErrorStream(), limits.outputBytes()));
                try {
                    try (var stream = process.getOutputStream()) {
                        stream.write(input);
                    }
                    if (!process.waitFor(limits.wallMillis() + 10000, TimeUnit.MILLISECONDS)
                            || process.exitValue() != 0) throw new AssertionError(phase + " failed or timed out");
                    byte[] out = stdout.get();
                    String err = new String(stderr.get(), StandardCharsets.US_ASCII);
                    var match = Pattern.compile("CC77 (\\d+) (\\d+) (\\d+)\\s*").matcher(err);
                    if (!match.matches()) throw new AssertionError("Missing fixture measurements");
                    return new Judge.Run(
                            out,
                            new Judge.Measurement(
                                    Long.parseLong(match.group(1)),
                                    (Long.parseLong(match.group(2)) + 999999) / 1000000,
                                    Long.parseLong(match.group(3)),
                                    out.length,
                                    Set.of()));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                } catch (java.util.concurrent.ExecutionException e) {
                    throw new IOException(e);
                } finally {
                    process.destroyForcibly();
                    remove();
                }
            }
        }

        private static byte[] readBounded(InputStream stream, int maximum) throws IOException {
            try (stream) {
                byte[] result = stream.readNBytes(maximum + 1);
                if (result.length > maximum) throw new IOException("Oversized fixture stream");
                return result;
            }
        }

        private void remove() throws IOException {
            if (!active) return;
            try {
                var deletion = new ProcessBuilder("docker", "rm", "-f", name)
                        .redirectErrorStream(true)
                        .start();
                if (!deletion.waitFor(10, TimeUnit.SECONDS)) {
                    deletion.destroyForcibly();
                    throw new IOException("Docker cleanup timed out");
                }
                if (deletion.exitValue() != 0
                        && !new String(deletion.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                                .contains("No such container"))
                    throw new AssertionError("Docker cleanup not confirmed");
                active = false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }

        @Override
        public void close() throws IOException {
            remove();
            try (var paths = Files.walk(work)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }

        @Override
        public void quarantine() {
            throw new AssertionError("Fixture execution or cleanup failed for " + name);
        }
    }
}

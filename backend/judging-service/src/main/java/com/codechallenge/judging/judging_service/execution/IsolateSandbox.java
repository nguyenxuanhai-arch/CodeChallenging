package com.codechallenge.judging.judging_service.execution;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

// One exclusive slot on a dedicated Linux VM. Inputs come from a verified runtime registry, never a request body.
// The supervisor must reconcile an existing slot directory with Submission before reuse after a crash.
final class IsolateSandbox implements Judge.Sandbox {
    record Profile(Path runtimeRoot, String sourceFile, List<String> prepare, List<String> execute) {
        Profile {
            prepare = List.copyOf(prepare);
            execute = List.copyOf(execute);
            if (!runtimeRoot.isAbsolute()
                    || runtimeRoot.toString().contains(":")
                    || !Files.isDirectory(runtimeRoot.resolve("usr"))
                    || !Set.of("main.c", "main.cpp", "Main.java", "main.py").contains(sourceFile)
                    || prepare.isEmpty()
                    || execute.isEmpty()) throw new IllegalArgumentException("Invalid runtime");
        }
    }

    private final Profile profile;
    private final byte[] source;
    private final Path slot;
    private final Path artifacts;
    private final int boxId;
    private final Reservation reservation;
    private boolean initialized;
    private boolean unsafe;
    private boolean preparationStarted;
    private boolean ready;

    IsolateSandbox(Path root, int boxId, java.util.UUID attempt, Profile profile, byte[] source) throws IOException {
        if (!root.isAbsolute() || boxId < 0 || !System.getProperty("os.name").equals("Linux"))
            throw new IOException("Dedicated Linux slot required");
        this.boxId = boxId;
        this.profile = profile;
        this.source = source.clone();
        slot = root.resolve("slot-" + boxId);
        reservation = reserve(root, boxId);
        try {
            Files.createDirectory(
                    slot, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            Files.writeString(slot.resolve("attempt"), attempt.toString(), StandardOpenOption.CREATE_NEW);
            artifacts = Files.createDirectory(slot.resolve("artifacts"));
        } catch (IOException | RuntimeException failure) {
            reservation.close();
            throw failure;
        }
    }

    // Keep the lock inode outside the disposable directory. A JVM crash releases the OS lock only.
    private record Reservation(Path path, FileChannel channel) implements java.io.Closeable {
        // Closing a second descriptor in this JVM can release the first POSIX lock.
        private static final Set<Path> HELD = java.util.concurrent.ConcurrentHashMap.newKeySet();

        public void close() throws IOException {
            if (!channel.isOpen()) return;
            channel.close();
            HELD.remove(path);
        }
    }

    private static Reservation reserve(Path root, int id) throws IOException {
        Path path = root.toRealPath().resolve("slot-" + id + ".lock");
        if (!Reservation.HELD.add(path)) throw new IOException("Busy slot");
        try {
            var channel = FileChannel.open(
                    path, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            try {
                if (channel.tryLock() == null) throw new IOException("Busy slot");
                return new Reservation(path, channel);
            } catch (IOException | RuntimeException failure) {
                channel.close();
                throw failure;
            }
        } catch (IOException | RuntimeException failure) {
            Reservation.HELD.remove(path);
            throw failure;
        }
    }

    // Caller must first reconcile the expired attempt with Submission. Never reclaim on startup alone.
    static void recover(Path root, int id, java.util.UUID attempt, int boxUid) throws IOException {
        if (!root.isAbsolute()
                || id < 0
                || boxUid <= 0
                || !System.getProperty("os.name").equals("Linux"))
            throw new IOException("Invalid recovery configuration");
        try (var lock = reserve(root, id)) {
            Path slot = root.resolve("slot-" + id);
            Path marker = slot.resolve("attempt");
            if (!Files.isDirectory(slot, LinkOption.NOFOLLOW_LINKS)
                    || !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)
                    || !Files.readString(marker).equals(attempt.toString()))
                throw new IOException("Slot attempt mismatch");
            try (var processes = Files.list(Path.of("/proc"))) {
                for (var entry : processes
                        .filter(p -> p.getFileName().toString().matches("[0-9]+"))
                        .toList()) {
                    try {
                        if (Files.getAttribute(entry, "unix:uid").equals(boxUid))
                            throw new IOException("Box process still running");
                    } catch (java.nio.file.NoSuchFileException exited) {
                        // Process exited between listing and stat.
                    }
                }
            }
            control(List.of("isolate", "--cg", "--box-id=" + id, "--cleanup"));
            removeSlot(slot);
        }
    }

    @Override
    public Judge.Preparation prepare(Judge.Limits limits) throws IOException {
        if (preparationStarted) throw new IOException("Attempt already prepared");
        preparationStarted = true;
        Path box = init(limits);
        try {
            Files.write(box.resolve(profile.sourceFile), source);
            var result = launch(box, limits, true, new byte[0]);
            if (result.measurement().firstSignals().equals(Set.of(Judge.Cause.EXIT)) && compilerDiagnostic)
                return Judge.Preparation.SOURCE_ERROR;
            if (!result.measurement().firstSignals().isEmpty()) return Judge.Preparation.FAILED;
            switch (profile.sourceFile) {
                case "main.py" -> Files.write(artifacts.resolve("main.py"), source);
                case "Main.java" -> {
                    Path classes = box.resolve("classes");
                    if (!Files.isDirectory(classes, LinkOption.NOFOLLOW_LINKS))
                        throw new IOException("Missing classes");
                    Path output = Files.createDirectory(artifacts.resolve("classes"));
                    try (var entries = Files.list(classes)) {
                        for (Path file : entries.toList()) {
                            if (!file.getFileName().toString().endsWith(".class"))
                                throw new IOException("Unexpected class output");
                            copy(file, output.resolve(file.getFileName()));
                        }
                    }
                    if (!Files.exists(output.resolve("Main.class"))) throw new IOException("Missing entry point");
                }
                default -> copy(box.resolve("main"), artifacts.resolve("main"));
            }
            ready = true;
            return Judge.Preparation.READY;
        } finally {
            cleanup();
        }
    }

    private static void copy(Path from, Path to) throws IOException {
        if (!Files.isRegularFile(from, LinkOption.NOFOLLOW_LINKS) || Files.size(from) > Judge.PREPARE.tempBytes())
            throw new IOException("Invalid build artifact");
        Files.copy(from, to, LinkOption.NOFOLLOW_LINKS);
        Files.setPosixFilePermissions(
                to,
                java.nio.file.attribute.PosixFilePermissions.fromString(
                        to.getFileName().toString().equals("main") ? "r-xr-xr-x" : "r--r--r--"));
    }

    @Override
    public Judge.Run run(byte[] stdin, Judge.Limits limits) throws IOException {
        if (!ready) throw new IOException("Attempt not prepared");
        Path box = init(limits);
        try {
            return launch(box, limits, false, stdin);
        } finally {
            cleanup();
        }
    }

    private List<String> command() {
        return new ArrayList<>(List.of("isolate", "--cg", "--box-id=" + boxId));
    }

    private Path init(Judge.Limits limits) throws IOException {
        if (!reservation.channel.isOpen() || unsafe || initialized) throw new IOException("Slot unavailable");
        var args = command();
        args.add("--quota=" + limits.tempBytes() / 1024 + ",4096");
        args.add("--init");
        initialized = true;
        String dir = control(args);
        if (!dir.startsWith("/") || dir.contains(":") || dir.contains("\n")) throw new IOException("Invalid box path");
        return Path.of(dir, "box");
    }

    private static String control(List<String> args) throws IOException {
        var process = new ProcessBuilder(args)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 0)
                throw new IOException("Isolate control failed");
            return new String(process.getInputStream().readNBytes(4096), java.nio.charset.StandardCharsets.UTF_8)
                    .strip();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } finally {
            process.destroyForcibly();
        }
    }

    private boolean compilerDiagnostic;

    private Judge.Run launch(Path box, Judge.Limits limits, boolean build, byte[] input) throws IOException {
        Path meta = slot.resolve("meta");
        Files.deleteIfExists(meta);
        var args = command();
        args.addAll(List.of(
                "--silent",
                "--meta=" + meta,
                "--no-default-dirs",
                "--dir=/box=" + box + ":rw",
                "--dir=/work=" + (build ? box + ":rw" : artifacts.toString()),
                "--dir=/tmp=" + box + ":rw",
                "--dir=/usr=" + profile.runtimeRoot.resolve("usr"),
                "--dir=/etc=" + profile.runtimeRoot.resolve("etc"),
                "--dir=/bin=" + profile.runtimeRoot.resolve("usr/bin"),
                "--dir=/lib=" + profile.runtimeRoot.resolve("usr/lib"),
                "--dir=/lib64=" + profile.runtimeRoot.resolve("usr/lib64"),
                "--dir=/dev:dev",
                "--dir=/proc=proc:fs",
                "--env=LANG=C.UTF-8",
                "--env=PATH=/usr/bin:/bin",
                "--time=" + BigDecimal.valueOf(limits.cpuMicros(), 6).toPlainString(),
                "--wall-time=" + BigDecimal.valueOf(limits.wallMillis(), 3).toPlainString(),
                "--cg-mem=" + limits.memoryBytes() / 1024,
                "--processes=" + limits.processes(),
                "--open-files=" + limits.openFiles(),
                "--fsize=" + limits.tempBytes() / 1024,
                "--run",
                "--"));
        var argv = new ArrayList<>(build ? profile.prepare : profile.execute);
        if (!argv.getFirst().startsWith("/")) argv.set(0, "/usr/bin/" + argv.getFirst());
        args.addAll(argv);
        var builder = new ProcessBuilder(args);
        builder.environment().clear();
        var process = builder.start();
        AtomicLong count = new AtomicLong();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var out = threads.submit(() -> capture(process.getInputStream(), process, count, limits.outputBytes()));
            var err = threads.submit(() -> capture(process.getErrorStream(), process, count, limits.outputBytes()));
            var writer = threads.submit(() -> {
                try (var stream = process.getOutputStream()) {
                    stream.write(input);
                    return null;
                } catch (IOException failure) {
                    return failure;
                }
            });
            try {
                if (!process.waitFor(limits.wallMillis() + 3000, TimeUnit.MILLISECONDS))
                    throw new IOException("Supervisor deadline");
                byte[] stdout = out.get();
                byte[] stderr = err.get();
                int exit = process.exitValue();
                var measurement = IsolateReport.parse(Files.readAllLines(meta), exit, count.get(), limits);
                if (exit == 0) {
                    var inputFailure = writer.get();
                    // Isolate has exited. A submission may close stdin or finish without consuming the input.
                    if (inputFailure != null && !closedInputPipe(inputFailure)) throw inputFailure;
                }
                if (build) {
                    compilerDiagnostic = sourceDiagnostic(
                            profile.sourceFile, new String(stderr, java.nio.charset.StandardCharsets.UTF_8));
                }
                return new Judge.Run(stdout, measurement);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            } catch (ExecutionException e) {
                throw new IOException(e);
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        }
    }

    static boolean closedInputPipe(IOException failure) {
        return "Broken pipe".equals(failure.getMessage()) || "Stream closed".equals(failure.getMessage());
    }

    private static final java.util.regex.Pattern PYTHON_DIAGNOSTIC =
            java.util.regex.Pattern.compile("(?m)^(?:Sorry: )?(?:SyntaxError|IndentationError|TabError):[^\\r\\n]*$");
    private static final java.util.regex.Pattern PYTHON_SOURCE =
            java.util.regex.Pattern.compile("(?m)^(?:[ \\t]*File \"/work/main\\.py\", line [0-9]+(?:, [^\\r\\n]*)?$"
                    + "|Sorry: (?:SyntaxError|IndentationError|TabError):[^\\r\\n]* "
                    + "\\((?:/work/)?main\\.py, line [0-9]+\\)$)");

    static boolean sourceDiagnostic(String source, String diagnostic) {
        if (!"main.py".equals(source)) return diagnostic.contains("error:") && diagnostic.contains(source);
        return PYTHON_DIAGNOSTIC.matcher(diagnostic).find()
                && PYTHON_SOURCE.matcher(diagnostic).find();
    }

    private static byte[] capture(InputStream stream, Process process, AtomicLong count, int limit) throws IOException {
        var data = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        try (stream) {
            for (int n; (n = stream.read(buffer)) != -1; ) {
                if (count.addAndGet(n) > limit) {
                    process.toHandle().destroy();
                    break;
                }
                data.write(buffer, 0, n);
            }
        }
        return data.toByteArray();
    }

    private void cleanup() throws IOException {
        if (!initialized) return;
        var args = command();
        args.add("--cleanup");
        try {
            control(args);
            initialized = false;
        } catch (IOException failure) {
            unsafe = true;
            throw failure;
        }
    }

    @Override
    public void close() throws IOException {
        if (!reservation.channel.isOpen()) return;
        try (reservation) {
            if (unsafe) throw new IOException("Slot needs reconciliation");
            cleanup();
            removeSlot(slot);
        }
    }

    private static void removeSlot(Path slot) throws IOException {
        try (var files = Files.walk(slot)) {
            for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }

    @Override
    public void quarantine() {
        // Preserve the slot reservation on disk. The next createDirectory fails closed.
        unsafe = true;
    }
}

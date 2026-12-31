package com.codechallenge.judging.judging_service.execution;

import com.codechallenge.judging.judging_service.runtime.RuntimeRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "judging.worker.execution-enabled", havingValue = "true")
public class IsolateRuntime {
    private final RuntimeRegistry registry;
    private final Path runtimeRoot;
    private final Path slotRoot;
    private final int boxId;
    private final int boxUid;

    public IsolateRuntime(
            RuntimeRegistry registry,
            @Value("${judging.worker.runtime-root}") Path runtimeRoot,
            @Value("${judging.worker.slot-root}") Path slotRoot,
            @Value("${judging.worker.box-id:0}") int boxId,
            @Value("${judging.worker.box-uid:0}") int boxUid)
            throws IOException {
        this.registry = registry;
        this.runtimeRoot = runtimeRoot.toRealPath();
        this.slotRoot = slotRoot.toRealPath();
        this.boxId = boxId;
        this.boxUid = boxUid;
        if (boxId < 0 || !System.getProperty("os.name").equals("Linux") || !Files.isWritable(this.slotRoot))
            throw new IOException("Dedicated Linux worker slot required");
    }

    public UUID abandonedAttempt() throws IOException {
        var marker = slotRoot.resolve("slot-" + boxId).resolve("attempt");
        if (boxUid <= 0 || !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) return null;
        return UUID.fromString(Files.readString(marker));
    }

    public void recover(UUID attempt) throws IOException {
        IsolateSandbox.recover(slotRoot, boxId, attempt, boxUid);
    }

    public Judge.Sandbox open(
            UUID attempt,
            String language,
            String digest,
            String suite,
            String engineRevision,
            PinnedCommands pinned,
            byte[] source)
            throws IOException {
        var lang = RuntimeRegistry.Language.valueOf(language);
        var artifact = registry.expected(lang);
        if (!artifact.digest().equals("sha256:" + digest)) throw new IOException("Pinned runtime unavailable");
        var execution = registry.resolve(lang, artifact, suite, engineRevision);
        var profile = execution.profile();
        if (!artifact.toolchain().equals(pinned.toolchain())
                || !profile.prepare().equals(pinned.compileArgs())
                || !profile.run().equals(pinned.runArgs())) throw new IOException("Pinned runtime commands mismatch");
        // Provisioning extracts verified images into immutable digest directories.
        var directory = runtimeRoot.resolve(digest);
        if (!directory.equals(directory.toRealPath()) || Files.isWritable(directory))
            throw new IOException("Runtime directory must be immutable to the worker");
        Path slot = slotRoot.resolve("slot-" + boxId);
        if (Files.exists(slot, LinkOption.NOFOLLOW_LINKS)) throw new SlotUnavailable();
        try {
            return new IsolateSandbox(
                    slotRoot,
                    boxId,
                    attempt,
                    new IsolateSandbox.Profile(directory, profile.source(), profile.prepare(), profile.run()),
                    source);
        } catch (java.nio.file.FileAlreadyExistsException stale) {
            throw new SlotUnavailable();
        }
    }

    public static final class SlotUnavailable extends IOException {
        SlotUnavailable() {
            super("Worker slot requires reconciliation");
        }
    }

    public record PinnedCommands(String toolchain, List<String> compileArgs, List<String> runArgs) {}
}

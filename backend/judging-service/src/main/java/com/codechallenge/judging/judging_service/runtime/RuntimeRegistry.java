package com.codechallenge.judging.judging_service.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public final class RuntimeRegistry {
    public enum Language {
        C,
        CPP,
        JAVA,
        PYTHON
    }

    public record Limits(
            int prepareSeconds,
            int prepareMiB,
            int cpuMs,
            int wallMs,
            int memoryMiB,
            int outputBytes,
            int processes,
            int tempMiB) {
        public Limits {
            if (prepareSeconds <= 0
                    || prepareMiB <= 0
                    || cpuMs <= 0
                    || wallMs <= 0
                    || memoryMiB <= 0
                    || outputBytes <= 0
                    || processes <= 0
                    || tempMiB <= 0) {
                throw new IllegalArgumentException("Invalid runtime limits");
            }
        }
    }

    public record Profile(String target, String standard, String source, List<String> prepare, List<String> run) {
        public Profile {
            prepare = List.copyOf(prepare);
            run = List.copyOf(run);
            if (prepare.isEmpty() || run.isEmpty() || !source.matches("[A-Za-z]+[.][a-z]+")) {
                throw new IllegalArgumentException("Invalid runtime profile");
            }
        }
    }

    public record Artifact(String digest, String toolchain) {
        public Artifact {
            if (!digest.matches("sha256:[0-9a-f]{64}") || toolchain.isBlank()) {
                throw new IllegalArgumentException("Invalid runtime identity");
            }
        }
    }

    public record Execution(
            Language language,
            int version,
            String configuration,
            Artifact artifact,
            Profile profile,
            Limits limits,
            String encoding,
            String testSetVersion,
            String engineRevision) {}

    private record Config(int version, String encoding, Limits limits, Map<Language, Profile> profiles) {}

    private record Lock(
            Map<Language, String> runtimeArtifacts,
            Map<Language, String> toolchains,
            String configuration,
            String fixtures) {}

    public record RunEvidence(UUID runId, Execution execution) {}

    private final ObjectMapper mapper;
    private final Config config;
    private final Lock lock;

    public RuntimeRegistry(ObjectMapper mapper) throws IOException {
        this.mapper = mapper;
        String json = new ClassPathResource("runtimes.json")
                .getContentAsString(StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        config = mapper.readValue(json, Config.class);
        lock = mapper.readValue(new ClassPathResource("runtime-lock.json").getContentAsByteArray(), Lock.class);
        if (!digest(json).equals(lock.configuration()) || !"UTF-8".equals(config.encoding()) || config.version() < 1) {
            throw new IllegalStateException("Invalid runtime configuration");
        }
        Objects.requireNonNull(config.limits());
        for (Language language : Language.values()) {
            Objects.requireNonNull(config.profiles().get(language));
            expected(language);
        }
    }

    public Artifact expected(Language language) {
        return new Artifact(
                lock.runtimeArtifacts().get(language), lock.toolchains().get(language));
    }

    // Worker supplies observed metadata, never values from a submission.
    public Execution resolve(Language language, Artifact observed, String testSetVersion, String engineRevision) {
        if (!expected(language).equals(observed) || testSetVersion.isBlank() || engineRevision.isBlank()) {
            throw new IllegalStateException("Unverified runtime or missing revision");
        }
        return new Execution(
                language,
                config.version(),
                lock.configuration(),
                observed,
                config.profiles().get(language),
                config.limits(),
                config.encoding(),
                testSetVersion,
                engineRevision);
    }

    // The caller owns the durable destination, lease and transaction for this run.
    public Execution recordRun(
            UUID runId,
            Language language,
            Artifact observed,
            String testSetVersion,
            String engineRevision,
            OutputStream destination)
            throws IOException {
        Objects.requireNonNull(runId);
        Execution execution = resolve(language, observed, testSetVersion, engineRevision);
        destination.write(mapper.writeValueAsBytes(new RunEvidence(runId, execution)));
        return execution;
    }

    private static String digest(String json) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

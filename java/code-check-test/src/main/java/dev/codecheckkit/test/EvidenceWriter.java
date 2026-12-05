package dev.codecheckkit.test;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Grava o que foi verificado, uma linha JSON por fato, num arquivo próprio deste processo de teste. */
public final class EvidenceWriter {

    public static final String OUT_VARIABLE = "CODECHECK_OUT";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path file;

    private EvidenceWriter(Path file) {
        this.file = file;
    }

    /** Vazio quando os testes não foram disparados pelo gate. */
    public static Optional<EvidenceWriter> fromEnvironment(Map<String, String> environment, String prefix) {
        String out = environment.get(OUT_VARIABLE);
        if (out == null || out.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new EvidenceWriter(Path.of(out, prefix + "-" + UUID.randomUUID() + ".jsonl")));
    }

    public synchronized void append(Map<String, ?> line) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, JSON.writeValueAsString(line) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        } catch (IOException e) {
            throw new UncheckedIOException("Não foi possível gravar a evidência em " + file, e);
        }
    }
}

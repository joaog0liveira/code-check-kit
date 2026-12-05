package dev.codecheckkit.gate.scanners;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

final class Reports {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Reports() {}

    /** Vazio quando o relatório não existe ou não é JSON válido. */
    static Optional<JsonNode> read(Path report) {
        if (!Files.isRegularFile(report)) {
            return Optional.empty();
        }
        try {
            JsonNode node = JSON.readTree(report.toFile());
            return node == null || node.isMissingNode() ? Optional.empty() : Optional.of(node);
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** Caminho relativo ao projeto, como aparece dentro do contêiner montado em /src. */
    static String relative(String path) {
        return path.startsWith("/src/") ? path.substring(5) : path;
    }
}

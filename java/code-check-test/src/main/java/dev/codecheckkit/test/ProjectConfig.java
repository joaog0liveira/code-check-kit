package dev.codecheckkit.test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.codecheckkit.annotations.RuleId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

/**
 * As seções {@code padroes} e {@code consultas} de {@code .codecheck/config.json}. O gate valida o arquivo inteiro.
 *
 * @param root pasta que contém {@code .codecheck}; sem configuração, a pasta de partida
 */
public record ProjectConfig(Path root, Map<RuleId, String> disabledRules, boolean freeze, int maxRepeated,
        Integer maxTotal) {

    public static final int DEFAULT_MAX_REPEATED = 5;

    public static ProjectConfig find(Path start) {
        Path from = start.toAbsolutePath().normalize();
        for (Path folder = from; folder != null; folder = folder.getParent()) {
            Path file = folder.resolve(".codecheck").resolve("config.json");
            if (Files.isRegularFile(file)) {
                return read(folder, file);
            }
        }
        return new ProjectConfig(from, Map.of(), false, DEFAULT_MAX_REPEATED, null);
    }

    private static ProjectConfig read(Path root, Path file) {
        JsonNode json;
        try {
            json = new ObjectMapper().readTree(file.toFile());
        } catch (IOException e) {
            throw new IllegalStateException("config.json: não foi possível ler (" + e.getMessage() + ").", e);
        }
        Map<RuleId, String> disabled = new EnumMap<>(RuleId.class);
        for (JsonNode item : json.path("padroes").path("desligadas")) {
            String id = item.path("regra").asText("");
            RuleId rule = RuleId.byId(id)
                    .orElseThrow(() -> new IllegalStateException("config.json: regra desconhecida '" + id + "'."));
            String reason = item.path("motivo").asText("").strip();
            if (reason.isEmpty()) {
                throw new IllegalStateException("config.json: informe o motivo para desligar '" + id + "'.");
            }
            disabled.put(rule, reason);
        }
        JsonNode queries = json.path("consultas");
        Integer maxTotal = limit(queries, "maxTotal");
        Integer maxRepeated = limit(queries, "maxRepetidas");
        return new ProjectConfig(root, Map.copyOf(disabled), json.path("padroes").path("congelar").asBoolean(false),
                maxRepeated == null ? DEFAULT_MAX_REPEATED : maxRepeated, maxTotal);
    }

    private static Integer limit(JsonNode queries, String key) {
        JsonNode value = queries.path(key);
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        if (!value.isInt() || value.asInt() < 1) {
            throw new IllegalStateException("config.json: '" + key + "' precisa ser um número inteiro maior que zero.");
        }
        return value.asInt();
    }
}

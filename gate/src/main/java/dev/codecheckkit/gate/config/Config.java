package dev.codecheckkit.gate.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Configuração do projeto analisado, em {@code .codecheck/config.json}. */
public record Config(Map<String, String> notApplicable) {

    private static final Set<String> CHECKS = Set.of("gitleaks", "semgrep", "trivy");

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    public static Config load(Path projectDir) {
        Path file = projectDir.resolve(".codecheck").resolve("config.json");
        if (Files.notExists(file)) {
            return new Config(Map.of());
        }
        FileModel model;
        try {
            model = JSON.readValue(file.toFile(), FileModel.class);
        } catch (UnrecognizedPropertyException e) {
            throw new ConfigException("config.json: chave desconhecida '" + e.getPropertyName() + "'.", e);
        } catch (IOException e) {
            throw new ConfigException("config.json: não foi possível ler (" + e.getMessage() + ").", e);
        }
        if (model == null) {
            throw new ConfigException("config.json: o arquivo precisa conter um objeto JSON.");
        }
        Map<String, String> notApplicable = new LinkedHashMap<>();
        for (Exemption item : model.naoSeAplica() == null ? List.<Exemption>of() : model.naoSeAplica()) {
            if (item == null) {
                throw new ConfigException("config.json: item vazio em 'naoSeAplica'.");
            }
            if (item.verificacao() == null || !CHECKS.contains(item.verificacao())) {
                throw new ConfigException("config.json: verificação desconhecida '" + item.verificacao() + "'.");
            }
            if (item.motivo() == null || item.motivo().isBlank()) {
                throw new ConfigException("config.json: informe o motivo para '" + item.verificacao() + "'.");
            }
            notApplicable.put(item.verificacao(), item.motivo().strip());
        }
        return new Config(Map.copyOf(notApplicable));
    }

    private record FileModel(List<Exemption> naoSeAplica) {}

    private record Exemption(String verificacao, String motivo) {}
}

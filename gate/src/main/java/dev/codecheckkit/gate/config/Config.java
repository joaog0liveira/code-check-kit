package dev.codecheckkit.gate.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import dev.codecheckkit.annotations.RuleId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Configuração do projeto analisado, em {@code .codecheck/config.json}. */
public record Config(Map<String, String> notApplicable, List<String> testCommand, Map<RuleId, String> disabledRules,
        boolean freeze, int maxRepeated, Integer maxTotal) {

    private static final Set<String> CHECKS = Set.of("gitleaks", "semgrep", "trivy", "testes", "padroes", "consultas",
            "regras");
    private static final int DEFAULT_MAX_REPEATED = 5;

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    public static Config load(Path projectDir) {
        Path file = projectDir.resolve(".codecheck").resolve("config.json");
        if (Files.notExists(file)) {
            return new Config(Map.of(), List.of(), Map.of(), false, DEFAULT_MAX_REPEATED, null);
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
        Patterns patterns = model.padroes() == null ? new Patterns(null, false) : model.padroes();
        Queries queries = model.consultas() == null ? new Queries(null, null) : model.consultas();
        Integer maxRepeated = positive(queries.maxRepetidas(), "maxRepetidas");
        return new Config(Map.copyOf(notApplicable), command(model.testes()), disabled(patterns), patterns.congelar(),
                maxRepeated == null ? DEFAULT_MAX_REPEATED : maxRepeated, positive(queries.maxTotal(), "maxTotal"));
    }

    private static List<String> command(Tests tests) {
        if (tests == null) {
            return List.of();
        }
        if (tests.comando() == null || tests.comando().isEmpty()
                || tests.comando().stream().anyMatch(part -> part == null || part.isBlank())) {
            throw new ConfigException("config.json: 'testes.comando' precisa ser uma lista sem itens vazios.");
        }
        return List.copyOf(tests.comando());
    }

    private static Map<RuleId, String> disabled(Patterns patterns) {
        Map<RuleId, String> disabled = new EnumMap<>(RuleId.class);
        for (Disabled item : patterns.desligadas() == null ? List.<Disabled>of() : patterns.desligadas()) {
            if (item == null) {
                throw new ConfigException("config.json: item vazio em 'padroes.desligadas'.");
            }
            RuleId rule = RuleId.byId(String.valueOf(item.regra()))
                    .orElseThrow(() -> new ConfigException("config.json: regra desconhecida '" + item.regra() + "'."));
            if (item.motivo() == null || item.motivo().isBlank()) {
                throw new ConfigException("config.json: informe o motivo para desligar '" + item.regra() + "'.");
            }
            disabled.put(rule, item.motivo().strip());
        }
        return Map.copyOf(disabled);
    }

    private static Integer positive(Integer value, String key) {
        if (value != null && value < 1) {
            throw new ConfigException("config.json: '" + key + "' precisa ser maior que zero.");
        }
        return value;
    }

    private record FileModel(List<Exemption> naoSeAplica, Tests testes, Patterns padroes, Queries consultas) {}

    private record Tests(List<String> comando) {}

    private record Patterns(List<Disabled> desligadas, boolean congelar) {}

    private record Disabled(String regra, String motivo) {}

    private record Queries(Integer maxRepetidas, Integer maxTotal) {}

    private record Exemption(String verificacao, String motivo) {}
}

package dev.codecheckkit.test;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.EvaluationResult;
import dev.codecheckkit.annotations.RuleId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Executa uma regra, grava a evidência e quebra o teste quando há violação. */
final class RuleRun {

    private static final int MAX_VIOLATIONS = 100;

    private RuleRun() {}

    static void run(RuleId id, JavaClasses classes, ProjectConfig config, Optional<EvidenceWriter> evidence) {
        run(id, classes, config, evidence, System.getenv());
    }

    static void run(RuleId id, JavaClasses classes, ProjectConfig config, Optional<EvidenceWriter> evidence,
            Map<String, String> environment) {
        if (config.disabledRules().containsKey(id)) {
            record(evidence, config, classes, id, "desligada", List.of());
            return;
        }
        if (classes.isEmpty()) {
            record(evidence, config, classes, id, "sem-classes", List.of());
            throw new AssertionError("Nenhuma classe analisada: confira os pacotes informados na classe de arquitetura.");
        }
        EvaluationResult result = CodeCheckRules.rule(id).evaluate(classes);
        List<String> violations = config.freeze()
                ? Freeze.remaining(id, result.getFailureReport().getDetails(), config.root(), environment)
                : result.getFailureReport().getDetails();
        record(evidence, config, classes, id, violations.isEmpty() ? "passou" : "falhou",
                violations.stream().limit(MAX_VIOLATIONS).toList());
        if (!violations.isEmpty()) {
            throw new AssertionError(id.id() + ":\n" + String.join("\n", violations));
        }
    }

    private static void record(Optional<EvidenceWriter> evidence, ProjectConfig config, JavaClasses classes, RuleId id,
            String status, List<String> violations) {
        evidence.ifPresent(writer -> writer.append(Map.of("regra", id.id(), "situacao", status, "congelado",
                config.freeze(), "modulos", AnalyzedModules.of(classes), "violacoes", violations)));
    }
}

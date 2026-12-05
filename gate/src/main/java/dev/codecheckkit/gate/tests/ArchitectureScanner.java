package dev.codecheckkit.gate.tests;

import com.fasterxml.jackson.databind.JsonNode;
import dev.codecheckkit.annotations.RuleId;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.core.Status;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** As regras estáticas do kit, avaliadas pelos testes do projeto. */
public class ArchitectureScanner implements Scanner {

    private static final String ID = "padroes";

    private final TestRun tests;

    public ArchitectureScanner(TestRun tests) {
        this.tests = tests;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean runsIn(Mode mode) {
        return mode == Mode.FULL;
    }

    @Override
    public CheckResult run(ScanContext context) throws IOException {
        TestRun.Execution execution = tests.execute(context);
        if (execution.failure() != null) {
            return CheckResult.notRun(ID, execution.failure());
        }
        Set<RuleId> evaluated = EnumSet.noneOf(RuleId.class);
        Set<String> violations = new LinkedHashSet<>();
        List<String> problems = new ArrayList<>();
        List<JsonNode> lines;
        try {
            lines = TestRun.evidence(context, "padroes");
        } catch (IOException e) {
            return CheckResult.notRun(ID, "Evidência de padrões ilegível: " + e.getMessage());
        }
        for (JsonNode line : lines) {
            String id = line.path("regra").asText("");
            RuleId rule = RuleId.byId(id).orElse(null);
            if (rule == null) {
                return CheckResult.notRun(ID, "Evidência com regra desconhecida: '" + id + "'.");
            }
            if (line.path("congelado").asBoolean(false) && !context.config().freeze()) {
                problems.add(id + " foi avaliada com congelamento que a configuração da raiz não liga");
            }
            switch (line.path("situacao").asText("")) {
                case "passou" -> evaluated.add(rule);
                case "falhou" -> {
                    evaluated.add(rule);
                    line.path("violacoes").forEach(violation -> violations.add(id + ": " + violation.asText()));
                    if (line.path("violacoes").isEmpty()) {
                        violations.add(id + ": falhou");
                    }
                }
                case "desligada" -> {
                    if (context.config().disabledRules().containsKey(rule)) {
                        evaluated.add(rule);
                    } else {
                        problems.add(id + " foi desligada fora da configuração da raiz");
                    }
                }
                default -> problems.add(id + " não analisou nenhuma classe: confira os pacotes");
            }
        }
        if (!violations.isEmpty()) {
            return CheckResult.found(ID, true, 0, List.copyOf(violations));
        }
        List<String> missing = EnumSet.allOf(RuleId.class).stream().filter(rule -> !evaluated.contains(rule))
                .map(RuleId::id).toList();
        if (!missing.isEmpty()) {
            problems.add("sem resultado: " + String.join(", ", missing)
                    + ". O projeto precisa de uma classe que estenda CodeCheckArchitectureTest");
        }
        if (!problems.isEmpty()) {
            return CheckResult.notRun(ID, String.join("; ", problems) + ".");
        }
        return new CheckResult(ID, Status.PASSED, false, 0, List.of(), notes(context));
    }

    private static String notes(ScanContext context) {
        String disabled = context.config().disabledRules().entrySet().stream()
                .map(entry -> "Desligada: " + entry.getKey().id() + " (" + entry.getValue() + ")")
                .sorted().collect(Collectors.joining("\n"));
        String frozen = context.config().freeze() ? "Violações antigas congeladas são aceitas." : "";
        return (disabled + "\n" + frozen).strip();
    }
}

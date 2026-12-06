package dev.codecheckkit.gate.tests;

import com.fasterxml.jackson.databind.JsonNode;
import dev.codecheckkit.annotations.RuleId;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Finding;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.scanners.ProjectFiles;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
        List<Finding> findings = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        Set<Path> covered = new LinkedHashSet<>();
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
            line.path("modulos").forEach(module -> covered.add(real(Path.of(module.asText()))));
            if (line.path("congelado").asBoolean(false) && !context.config().freeze()) {
                problems.add(id + " foi avaliada com congelamento que a configuração da raiz não liga");
            }
            switch (line.path("situacao").asText("")) {
                case "passou" -> evaluated.add(rule);
                case "falhou" -> {
                    evaluated.add(rule);
                    line.path("violacoes").forEach(violation -> {
                        violations.add(id + ": " + violation.asText());
                        findings.add(new Finding(id, violation.asText(), 0, true, id + ": " + violation.asText()));
                    });
                    if (line.path("violacoes").isEmpty()) {
                        violations.add(id + ": falhou");
                        findings.add(new Finding(id, "falhou", 0, true, id + ": falhou"));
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
        List<String> missing = EnumSet.allOf(RuleId.class).stream().filter(rule -> !evaluated.contains(rule))
                .map(RuleId::id).toList();
        if (!missing.isEmpty()) {
            problems.add("sem resultado: " + String.join(", ", missing)
                    + ". O projeto precisa de uma classe que estenda CodeCheckArchitectureTest");
        }
        List<String> unread = modules(context).entrySet().stream()
                .filter(module -> !covered.contains(module.getKey())).map(Map.Entry::getValue).toList();
        if (missing.isEmpty() && !unread.isEmpty()) {
            problems.add("módulos com código que nenhuma regra analisou: " + String.join(", ", unread)
                    + ". Cada um precisa ser alcançado por uma classe de arquitetura");
        }
        if (!problems.isEmpty()) {
            // Violação liberada por exceção some do resultado: sem a análise completa, nunca "passou".
            String seen = violations.isEmpty() ? "" : " Violações já vistas: " + String.join("; ", violations) + ".";
            return CheckResult.notRun(ID, String.join("; ", problems) + "." + seen);
        }
        if (!violations.isEmpty()) {
            return CheckResult.found(ID, true, 0, List.copyOf(violations), List.copyOf(findings));
        }
        return new CheckResult(ID, Status.PASSED, false, 0, List.of(), notes(context));
    }

    /** Pastas com código Java principal, com o nome relativo de cada uma. */
    private static Map<Path, String> modules(ScanContext context) throws IOException {
        Map<Path, String> modules = new LinkedHashMap<>();
        for (Path file : ProjectFiles.list(context)) {
            String path = file.toString().replace(File.separatorChar, '/');
            int source = ("/" + path).indexOf("/src/main/java/");
            if (source >= 0 && path.endsWith(".java") && !path.endsWith("-info.java")) {
                String name = source == 0 ? "" : path.substring(0, source - 1);
                modules.put(real(context.projectDir().resolve(name)), name.isEmpty() ? "(raiz)" : name);
            }
        }
        return modules;
    }

    private static Path real(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }

    private static String notes(ScanContext context) {
        String disabled = context.config().disabledRules().entrySet().stream()
                .map(entry -> "Desligada: " + entry.getKey().id() + " (" + entry.getValue() + ")")
                .sorted().collect(Collectors.joining("\n"));
        String frozen = context.config().freeze() ? "Violações antigas congeladas são aceitas." : "";
        return (disabled + "\n" + frozen).strip();
    }
}

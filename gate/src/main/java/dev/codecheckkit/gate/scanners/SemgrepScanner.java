package dev.codecheckkit.gate.scanners;

import com.fasterxml.jackson.databind.JsonNode;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.process.DockerCommand;
import dev.codecheckkit.gate.process.ProcessOutcome;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.StreamSupport;

/** Padrões no código, somente com as regras locais do kit. */
public class SemgrepScanner implements Scanner {

    private static final String ID = "semgrep";
    private static final Set<String> UNREADABLE =
            Set.of("PartialParsing", "Syntax error", "Lexical error", "Timeout");
    private static final Set<String> OTHER_LANGUAGES =
            Set.of("cs", "js", "jsx", "mjs", "cjs", "ts", "tsx", "py", "go", "php");
    private static final String SCOPE =
            "Analisado só com as regras do kit: SQL concatenado e dado sensível em log.";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean runsIn(Mode mode) {
        return true;
    }

    @Override
    public CheckResult run(ScanContext context) throws IOException {
        Path report = context.outDir().resolve("semgrep.json");
        Files.deleteIfExists(report);
        ProcessOutcome outcome = context.runner().run(DockerCommand.image(context.images().semgrep())
                .readOnly(context.projectDir(), "/src")
                .writable(context.outDir(), "/out")
                .readOnly(context.rulesDir().resolve("semgrep"), "/rules")
                .env("GIT_CONFIG_COUNT", "1")
                .env("GIT_CONFIG_KEY_0", "safe.directory")
                .env("GIT_CONFIG_VALUE_0", "*")
                .args("semgrep", "scan", "--config", "/rules", "--metrics=off", "--disable-version-check",
                        "--disable-nosem", "--x-ignore-semgrepignore-files", "--max-target-bytes", "0",
                        "--error", "--exclude", ".codecheck",
                        // Código minificado é gerado e costuma travar a análise; ele aparece como não analisado.
                        "--exclude", "*.min.js",
                        "--json", "--output", "/out/semgrep.json", "/src")
                .build(), Duration.ofMinutes(15));
        if (outcome.timedOut()) {
            return CheckResult.notRun(ID, "Tempo esgotado.");
        }
        if (outcome.exitCode() != 0 && outcome.exitCode() != 1) {
            return CheckResult.notRun(ID,
                    "O Semgrep terminou com erro (saída " + outcome.exitCode() + "). " + Tail.of(outcome.stderr()));
        }
        JsonNode json = Reports.read(report).filter(node -> node.path("results").isArray()).orElse(null);
        if (json == null) {
            return CheckResult.notRun(ID, "O relatório está ausente ou ilegível.");
        }
        Set<String> unread = new LinkedHashSet<>();
        Set<String> failures = new LinkedHashSet<>();
        for (JsonNode error : json.path("errors")) {
            String path = Reports.relative(error.path("path").asText("erro sem arquivo"));
            (tolerated(error) ? unread : failures).add(path);
        }
        if (!failures.isEmpty()) {
            failures.addAll(unread);
            return CheckResult.notRun(ID, "Análise incompleta: " + String.join(", ", failures));
        }
        JsonNode scanned = json.path("paths").path("scanned");
        if (scanned.isEmpty()) {
            return CheckResult.notRun(ID, "O Semgrep não analisou nenhum arquivo.");
        }
        if (StreamSupport.stream(scanned.spliterator(), false)
                .allMatch(path -> unread.contains(Reports.relative(path.asText())))) {
            return CheckResult.notRun(ID, "O Semgrep não leu nenhum arquivo por inteiro: " + String.join(", ", unread));
        }
        JsonNode results = json.path("results");
        if (outcome.exitCode() == 1 && results.isEmpty()) {
            return CheckResult.notRun(ID, "A saída 1 não combina com o relatório vazio.");
        }
        List<String> blocking = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (JsonNode result : results) {
            String rule = result.path("check_id").asText("regra");
            String line = rule.substring(rule.lastIndexOf('.') + 1) + " "
                    + Reports.relative(result.path("path").asText("?")) + ":" + result.path("start").path("line").asInt();
            (result.path("extra").path("severity").asText().equals("ERROR") ? blocking : warnings).add(line);
        }
        unread.forEach(path -> warnings.add("não lido por inteiro pelo Semgrep: " + path));
        warnings.addAll(UncoveredLanguages.list(ProjectFiles.list(context), scanned));
        if (blocking.isEmpty() && warnings.isEmpty()) {
            return new CheckResult(ID, Status.PASSED, false, 0, List.of(), SCOPE);
        }
        List<String> evidence = new ArrayList<>(blocking);
        evidence.addAll(warnings);
        return new CheckResult(ID, Status.FOUND, !blocking.isEmpty(), warnings.size(), evidence, SCOPE);
    }

    /**
     * Arquivo de outra linguagem que o Semgrep não leu por inteiro ou não terminou a tempo vira aviso, para não
     * derrubar a análise do resto. Em Java, e para qualquer outro erro, a análise não conta.
     */
    private static boolean tolerated(JsonNode error) {
        JsonNode type = error.path("type");
        String kind = type.isArray() ? type.path(0).asText("") : type.asText("");
        String path = error.path("path").asText("");
        return UNREADABLE.contains(kind) && path.startsWith("/src/")
                && OTHER_LANGUAGES.contains(path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
    }
}

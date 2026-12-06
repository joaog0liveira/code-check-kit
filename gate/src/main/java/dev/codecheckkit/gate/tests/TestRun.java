package dev.codecheckkit.gate.tests;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.codecheckkit.gate.config.Suite;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.process.ProcessOutcome;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Os testes do projeto, executados uma única vez por análise, e o que eles gravaram. */
public class TestRun {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * {@code failure} preenchido significa que não há resultado confiável. {@code exitCode} é a primeira saída
     * diferente de zero, {@code cases} vem dos relatórios e {@code unproven} lista as suítes sem prova de execução.
     */
    record Execution(String failure, int exitCode, List<TestCaseResult> cases, List<String> unproven) {

        private static Execution failed(String failure) {
            return new Execution(failure, -1, List.of(), List.of());
        }
    }

    private ScanContext executedFor;
    private Execution execution;

    Execution execute(ScanContext context) {
        if (executedFor != context) {
            execution = run(context);
            executedFor = context;
        }
        return execution;
    }

    /** As linhas de todos os arquivos de evidência com o prefixo. Linha ilegível é erro. */
    static List<JsonNode> evidence(ScanContext context, String prefix) throws IOException {
        List<JsonNode> lines = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(context.outDir(), prefix + "-*.jsonl")) {
            for (Path file : files) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    if (!line.isBlank()) {
                        lines.add(JSON.readTree(line));
                    }
                }
            }
        }
        return lines;
    }

    private static Execution run(ScanContext context) {
        List<Suite> suites = context.config().suites().isEmpty()
                ? List.of(new Suite("projeto", "", List.of(), List.of())) : context.config().suites();
        List<String> failures = new ArrayList<>();
        List<TestCaseResult> cases = new ArrayList<>();
        List<String> unproven = new ArrayList<>();
        StringBuilder log = new StringBuilder();
        int exitCode = 0;
        // Todas as suítes rodam, mesmo que uma falhe: o resumo precisa mostrar tudo.
        for (Suite suite : suites) {
            String label = suites.size() == 1 ? "" : "Suíte " + suite.name() + ": ";
            try {
                Path folder = context.projectDir().resolve(suite.folder());
                if (!Files.isDirectory(folder) || !folder.toRealPath().startsWith(context.projectDir().toRealPath())) {
                    failures.add("Suíte " + suite.name() + ": a pasta '" + suite.folder() + "' não existe dentro do projeto.");
                    continue;
                }
                List<String> command = TestCommand.of(folder, suite.command());
                if (command.isEmpty()) {
                    failures.add(label + "Não há pom.xml nem build.gradle: informe 'testes.comando' no config.json.");
                    continue;
                }
                Map<Path, Object> before = ReportFiles.snapshot(folder, suite.reports());
                long proven = executedByLibrary(context);
                ProcessOutcome outcome = context.runner().run(command, Duration.ofMinutes(30), folder,
                        Map.of("CODECHECK_OUT", context.outDir().toString(), "CODECHECK_CONGELAR", "0"));
                if (!label.isEmpty()) {
                    log.append("=== ").append(suite.name()).append(" ===\n");
                }
                log.append(outcome.stdout()).append(outcome.stderr());
                Files.writeString(context.outDir().resolve("testes.log"), log, StandardCharsets.UTF_8);
                if (outcome.timedOut()) {
                    failures.add(label + "Os testes passaram de 30 minutos e foram interrompidos.");
                    continue;
                }
                if (exitCode == 0) {
                    exitCode = outcome.exitCode();
                }
                if (!suite.reports().isEmpty()) {
                    String problem = readReports(ReportFiles.changed(before,
                            ReportFiles.snapshot(folder, suite.reports())), cases);
                    if (problem != null) {
                        unproven.add("Suíte " + suite.name() + ": " + problem);
                    }
                } else if (suites.size() > 1 && executedByLibrary(context) == proven) {
                    unproven.add("Suíte " + suite.name() + ": nenhum teste foi comprovado pela biblioteca do kit; "
                            + "configure 'relatorios' se ela não for Java.");
                }
            } catch (IOException e) {
                failures.add(label + "Não foi possível executar os testes: " + e.getMessage());
            }
        }
        return failures.isEmpty()
                ? new Execution(null, exitCode, List.copyOf(cases), List.copyOf(unproven))
                : Execution.failed(String.join(" ", failures));
    }

    /** Devolve o motivo quando os relatórios não provam que algum teste rodou. */
    private static String readReports(List<Path> reports, List<TestCaseResult> cases) {
        if (reports.isEmpty()) {
            return "nenhum relatório novo apareceu: confira o comando e o padrão em 'relatorios'.";
        }
        List<TestCaseResult> read = new ArrayList<>();
        try {
            for (Path report : reports) {
                read.addAll(JUnitReports.read(report));
            }
        } catch (IOException e) {
            return e.getMessage();
        }
        cases.addAll(read);
        return read.stream().allMatch(result -> result.status().equals("pulado"))
                ? "nenhum teste foi executado, segundo os relatórios." : null;
    }

    private static long executedByLibrary(ScanContext context) throws IOException {
        return evidence(context, "testes").stream().mapToLong(line -> line.path("executados").asLong()).sum();
    }
}

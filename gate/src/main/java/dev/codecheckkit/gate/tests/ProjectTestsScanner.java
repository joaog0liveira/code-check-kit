package dev.codecheckkit.gate.tests;

import com.fasterxml.jackson.databind.JsonNode;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.core.Status;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Os testes do projeto passaram? */
public class ProjectTestsScanner implements Scanner {

    private static final String ID = "testes";
    private static final int SHOWN = 20;

    private final TestRun tests;

    public ProjectTestsScanner(TestRun tests) {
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
        List<JsonNode> recorded;
        try {
            recorded = TestRun.evidence(context, "testes");
        } catch (IOException e) {
            return CheckResult.notRun(ID, "Evidência de testes ilegível: " + e.getMessage());
        }
        long executed = execution.cases().stream().filter(result -> !result.status().equals("pulado")).count();
        List<TestCaseResult> broken = execution.cases().stream()
                .filter(result -> result.status().equals("falhou")).toList();
        long failed = broken.size();
        for (JsonNode line : recorded) {
            executed += line.path("executados").asLong();
            failed += line.path("falharam").asLong();
        }
        List<String> names = broken.stream().limit(SHOWN)
                .map(result -> shortened(result.type() + "#" + result.name()) + " falhou").toList();
        if (execution.exitCode() == 0) {
            if (failed > 0) {
                List<String> evidence = new ArrayList<>();
                evidence.add(failed + " testes falharam, embora o build tenha saído com 0");
                evidence.addAll(names);
                return CheckResult.found(ID, true, 0, evidence);
            }
            if (!execution.unproven().isEmpty()) {
                return CheckResult.notRun(ID, String.join(" ", execution.unproven()));
            }
            return executed == 0
                    ? CheckResult.notRun(ID, "Nenhum teste do projeto foi comprovadamente executado: confira se o "
                            + "comando não os pula e se a biblioteca do kit está no projeto (JUnit 5).")
                    : new CheckResult(ID, Status.PASSED, false, 0, List.of(), executed + " testes executados.");
        }
        String log = "o comando de testes saiu com " + execution.exitCode() + "; veja .codecheck/out/testes.log";
        boolean reachedTests = !recorded.isEmpty() || !execution.cases().isEmpty()
                || !TestRun.evidence(context, "padroes").isEmpty()
                || !TestRun.evidence(context, "consultas").isEmpty();
        // Sem nenhuma evidência, o mais provável é que o projeto nem tenha chegado a testar.
        if (!reachedTests) {
            return CheckResult.notRun(ID, String.join(" ", Stream.concat(Stream.of(log),
                    execution.unproven().stream()).toList()));
        }
        List<String> evidence = new ArrayList<>();
        evidence.add(log);
        evidence.addAll(names);
        return CheckResult.found(ID, true, 0, evidence);
    }

    private static String shortened(String name) {
        String line = name.replaceAll("\\s+", " ");
        return line.length() > 200 ? line.substring(0, 200) + "…" : line;
    }
}

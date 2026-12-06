package dev.codecheckkit.gate.tests;

import com.fasterxml.jackson.databind.JsonNode;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Finding;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.core.Status;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** N+1 e excesso de consultas, pelas medições que os testes de integração gravaram. */
public class QueryScanner implements Scanner {

    private static final String ID = "consultas";

    private final TestRun tests;

    public QueryScanner(TestRun tests) {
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
        List<JsonNode> requests;
        try {
            requests = TestRun.evidence(context, "consultas");
        } catch (IOException e) {
            return CheckResult.notRun(ID, "Evidência de consultas ilegível: " + e.getMessage());
        }
        if (requests.isEmpty()) {
            return CheckResult.notRun(ID, "Nenhuma requisição foi medida: é preciso um teste de integração que faça "
                    + "requisições, com a biblioteca do kit no projeto.");
        }
        Set<String> violations = new LinkedHashSet<>();
        List<Finding> findings = new ArrayList<>();
        Set<String> loosened = new LinkedHashSet<>();
        long seen = 0;
        for (JsonNode request : requests) {
            if (!request.path("requisicao").isTextual() || !request.path("total").isInt()
                    || !request.path("maiorRepeticao").isInt()) {
                return CheckResult.notRun(ID, "Medição incompleta na evidência de consultas.");
            }
            String name = request.path("requisicao").asText();
            int projectRepeated = context.config().maxRepeated();
            int repeatedLimit = Math.min(projectRepeated, request.path("limiteRepeticao").asInt(projectRepeated));
            Integer projectTotal = context.config().maxTotal();
            if (projectTotal != null && request.path("limiteTotal").asInt(0) > projectTotal) {
                loosened.add("Limite total afrouxado por teste em " + name + ": " + request.path("limiteTotal").asInt()
                        + " (projeto: " + projectTotal + ")");
            }
            Integer totalLimit = request.path("limiteTotal").isInt()
                    ? Integer.valueOf(request.path("limiteTotal").asInt()) : context.config().maxTotal();
            int repeated = request.path("maiorRepeticao").asInt();
            int total = request.path("total").asInt();
            seen += total;
            if (repeated > repeatedLimit) {
                String text = name + ": mesma consulta " + repeated + " vezes (limite " + repeatedLimit + "): "
                        + request.path("consulta").asText();
                violations.add(text);
                findings.add(new Finding("consulta-repetida", name, 0, true, text));
            }
            if (totalLimit != null && total > totalLimit) {
                String text = name + ": " + total + " consultas (limite " + totalLimit + ")";
                violations.add(text);
                findings.add(new Finding("total-de-consultas", name, 0, true, text));
            }
        }
        if (violations.isEmpty() && seen == 0) {
            return CheckResult.notRun(ID, "Requisições foram medidas, mas nenhuma consulta foi vista: o DataSource "
                    + "não passou pelo contador, ou os testes substituem o acesso ao banco.");
        }
        return new CheckResult(ID, violations.isEmpty() ? Status.PASSED : Status.FOUND, !violations.isEmpty(), 0,
                List.copyOf(violations), String.join("\n", loosened), List.copyOf(findings));
    }
}

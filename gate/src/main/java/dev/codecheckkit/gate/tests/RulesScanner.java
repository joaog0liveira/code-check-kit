package dev.codecheckkit.gate.tests;

import com.fasterxml.jackson.databind.JsonNode;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.rules.BusinessRule;
import dev.codecheckkit.gate.rules.RuleBook;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Regras de negócio confirmadas pela pessoa: as que citam teste são provadas por ele. */
public class RulesScanner implements Scanner {

    private static final String ID = "regras";

    private final TestRun tests;

    public RulesScanner(TestRun tests) {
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
        Optional<List<BusinessRule>> book = RuleBook.read(context.projectDir());
        if (book.isEmpty()) {
            return CheckResult.notRun(ID, "Falta .codecheck/regras.md: escreva as regras do projeto ou declare "
                    + "'regras' em naoSeAplica.");
        }
        List<BusinessRule> confirmed = book.get().stream().filter(BusinessRule::confirmed).toList();
        String pending = book.get().stream().filter(rule -> !rule.confirmed()).map(BusinessRule::id)
                .collect(Collectors.joining(", "));
        List<String> blocking = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (confirmed.isEmpty()) {
            warnings.add("nenhuma regra confirmada");
        }
        List<JsonNode> results = List.of();
        if (confirmed.stream().anyMatch(rule -> !rule.tests().isEmpty())) {
            TestRun.Execution execution = tests.execute(context);
            if (execution.failure() != null) {
                return CheckResult.notRun(ID, execution.failure());
            }
            try {
                results = TestRun.evidence(context, "testes");
            } catch (IOException e) {
                return CheckResult.notRun(ID, "Evidência de testes ilegível: " + e.getMessage());
            }
        }
        int proven = 0;
        for (BusinessRule rule : confirmed) {
            String name = rule.id() + " (" + rule.title() + "): ";
            if (rule.tests().isEmpty()) {
                warnings.add(name + "confirmada sem teste");
                continue;
            }
            int before = blocking.size();
            for (String test : rule.tests()) {
                Set<String> statuses = results.stream().filter(line -> matches(test, line.path("teste").asText("")))
                        .map(line -> line.path("situacao").asText("")).collect(Collectors.toSet());
                if (statuses.contains("falhou")) {
                    blocking.add(name + test + " falhou");
                } else if (statuses.isEmpty()) {
                    blocking.add(name + test + " não rodou");
                } else if (!statuses.equals(Set.of("passou"))) {
                    blocking.add(name + test + " foi pulado");
                }
            }
            if (blocking.size() == before) {
                proven++;
            }
        }
        String detail = (proven == 1 ? "1 regra confirmada provada por teste."
                : proven + " regras confirmadas provadas por teste.")
                + (pending.isEmpty() ? "" : "\nRascunhos esperando revisão: " + pending);
        List<String> evidence = new ArrayList<>(blocking);
        evidence.addAll(warnings);
        return new CheckResult(ID, evidence.isEmpty() ? Status.PASSED : Status.FOUND, !blocking.isEmpty(),
                warnings.size(), evidence, detail);
    }

    /** {@code wanted} pode vir com ou sem pacote; classes internas aceitam ponto ou cifrão. */
    private static boolean matches(String wanted, String actual) {
        int mark = actual.indexOf('#');
        int wantedMark = wanted.indexOf('#');
        // "Classe#*" é uma falha da classe inteira: vale para qualquer método dela.
        if (mark < 0 || !actual.endsWith("#*") && !actual.substring(mark).equals(wanted.substring(wantedMark))) {
            return false;
        }
        String type = actual.substring(0, mark).replace('$', '.');
        String wantedType = wanted.substring(0, wantedMark).replace('$', '.');
        return type.equals(wantedType) || type.endsWith("." + wantedType);
    }
}

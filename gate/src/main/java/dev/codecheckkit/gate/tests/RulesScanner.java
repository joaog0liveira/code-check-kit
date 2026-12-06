package dev.codecheckkit.gate.tests;

import com.fasterxml.jackson.databind.JsonNode;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.rules.BusinessRule;
import dev.codecheckkit.gate.rules.RuleBook;
import dev.codecheckkit.gate.rules.TestRef;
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
        List<TestCaseResult> results = new ArrayList<>();
        List<String> unproven = List.of();
        if (confirmed.stream().anyMatch(rule -> !rule.tests().isEmpty())) {
            TestRun.Execution execution = tests.execute(context);
            if (execution.failure() != null) {
                return CheckResult.notRun(ID, execution.failure());
            }
            unproven = execution.unproven();
            results.addAll(execution.cases());
            try {
                results.addAll(recorded(context));
            } catch (IOException e) {
                return CheckResult.notRun(ID, "Evidência de testes ilegível: " + e.getMessage());
            }
        }
        int proven = 0;
        boolean failed = false;
        for (BusinessRule rule : confirmed) {
            String name = rule.id() + " (" + rule.title() + "): ";
            if (rule.tests().isEmpty()) {
                warnings.add(name + "confirmada sem teste");
                continue;
            }
            int before = blocking.size();
            for (TestRef test : rule.tests()) {
                Set<String> statuses = results.stream().filter(result -> matches(test, result))
                        .map(TestCaseResult::status).collect(Collectors.toSet());
                if (statuses.contains("falhou")) {
                    failed = true;
                    blocking.add(name + test + " falhou");
                } else if (statuses.isEmpty()) {
                    blocking.add(name + test + " não rodou" + similar(test, results));
                } else if (!statuses.equals(Set.of("passou"))) {
                    blocking.add(name + test + " foi pulado");
                }
            }
            if (blocking.size() == before) {
                proven++;
            }
        }
        // Uma suíte sem prova pode esconder a falha do mesmo teste: só uma falha vista dispensa o "não rodou".
        if (!failed && !unproven.isEmpty()) {
            return CheckResult.notRun(ID, String.join(" ", unproven));
        }
        String detail = (proven == 1 ? "1 regra confirmada provada por teste."
                : proven + " regras confirmadas provadas por teste.")
                + (pending.isEmpty() ? "" : "\nRascunhos esperando revisão: " + pending);
        List<String> evidence = new ArrayList<>(blocking);
        evidence.addAll(warnings);
        return new CheckResult(ID, evidence.isEmpty() ? Status.PASSED : Status.FOUND, !blocking.isEmpty(),
                warnings.size(), evidence, detail);
    }

    /** O que a biblioteca Java do kit gravou, no mesmo formato dos relatórios. */
    private static List<TestCaseResult> recorded(ScanContext context) throws IOException {
        List<TestCaseResult> results = new ArrayList<>();
        for (JsonNode line : TestRun.evidence(context, "testes")) {
            String test = line.path("teste").asText("");
            int mark = test.indexOf('#');
            if (mark >= 0) {
                results.add(new TestCaseResult(test.substring(0, mark), test.substring(mark + 1),
                        line.path("situacao").asText("")));
            }
        }
        return results;
    }

    private static boolean matches(TestRef wanted, TestCaseResult actual) {
        // "*" com falha é a classe inteira quebrada: vale para qualquer método. Sem falha, não prova nada.
        if (!sameType(wanted.type(), actual.type())) {
            return false;
        }
        if (actual.name().equals("*") ? actual.status().equals("falhou") : actual.name().equals(wanted.name())) {
            return true;
        }
        // Casos parametrizados: "metodo(int)[1]" ou "metodo[x]".
        return !wanted.literal() && actual.name().replaceFirst("[(\\[].*$", "").equals(wanted.name());
    }

    /** A classe pode ser citada sem o pacote ou a pasta; classes internas aceitam ponto ou cifrão. */
    private static boolean sameType(String wanted, String actual) {
        String type = actual.replace('$', '.').replace('\\', '/');
        String expected = wanted.replace('$', '.').replace('\\', '/');
        return type.equals(expected) || type.endsWith("." + expected) || type.endsWith("/" + expected);
    }

    private static String similar(TestRef wanted, List<TestCaseResult> results) {
        String names = results.stream().filter(result -> sameType(wanted.type(), result.type()))
                .map(TestCaseResult::name).distinct().limit(3).collect(Collectors.joining(", "));
        return names.isEmpty() ? "" : " (nessa classe há: " + names + ")";
    }
}

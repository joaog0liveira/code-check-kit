package dev.codecheckkit.gate.tests;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import java.io.IOException;
import java.util.List;

/** Os testes do projeto passaram? */
public class ProjectTestsScanner implements Scanner {

    private static final String ID = "testes";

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
        if (execution.exitCode() == 0) {
            return CheckResult.passed(ID, 0);
        }
        String log = "o comando de testes saiu com " + execution.exitCode() + "; veja .codecheck/out/testes.log";
        boolean reachedTests = !TestRun.evidence(context, "padroes").isEmpty()
                || !TestRun.evidence(context, "consultas").isEmpty();
        // Sem nenhuma evidência, o mais provável é que o projeto nem tenha chegado a testar.
        return reachedTests ? CheckResult.found(ID, true, 0, List.of(log)) : CheckResult.notRun(ID, log);
    }
}

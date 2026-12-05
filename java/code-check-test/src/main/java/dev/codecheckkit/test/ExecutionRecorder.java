package dev.codecheckkit.test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

/** Prova de que testes do projeto rodaram: o código de saída do build sozinho não garante isso. */
public class ExecutionRecorder implements TestExecutionListener {

    private final AtomicInteger executed = new AtomicInteger();
    private final AtomicInteger failed = new AtomicInteger();

    @Override
    public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
        if (fromKit(identifier.getUniqueId())) {
            return;
        }
        if (identifier.isTest()) {
            executed.incrementAndGet();
        }
        if (result.getStatus() == TestExecutionResult.Status.FAILED) {
            failed.incrementAndGet();
        }
    }

    @Override
    public void testPlanExecutionFinished(TestPlan plan) {
        int ran = executed.getAndSet(0);
        int broken = failed.getAndSet(0);
        EvidenceWriter.fromEnvironment(System.getenv(), "testes")
                .ifPresent(writer -> writer.append(Map.of("executados", ran, "falharam", broken)));
    }

    /** As regras do kit são testes dinâmicos: não contam como testes do projeto. */
    static boolean fromKit(String uniqueId) {
        return uniqueId.contains("[test-factory:codeCheck()]");
    }
}

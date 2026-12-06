package dev.codecheckkit.test;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

/** Prova de que testes do projeto rodaram: o código de saída do build sozinho não garante isso. */
public class ExecutionRecorder implements TestExecutionListener {

    private final AtomicInteger executed = new AtomicInteger();
    private final AtomicInteger failed = new AtomicInteger();
    private final Optional<EvidenceWriter> evidence;

    public ExecutionRecorder() {
        this(System.getenv());
    }

    ExecutionRecorder(Map<String, String> environment) {
        this.evidence = EvidenceWriter.fromEnvironment(environment, "testes");
    }

    @Override
    public void executionSkipped(TestIdentifier identifier, String reason) {
        each(identifier, "pulado");
    }

    @Override
    public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
        if (fromKit(identifier.getUniqueId())) {
            return;
        }
        if (identifier.isTest()) {
            executed.incrementAndGet();
            each(identifier, switch (result.getStatus()) {
                case SUCCESSFUL -> "passou";
                case FAILED -> "falhou";
                case ABORTED -> "pulado";
            });
        }
        if (result.getStatus() == TestExecutionResult.Status.FAILED) {
            failed.incrementAndGet();
            if (!identifier.isTest()) {
                containerFailed(identifier);
            }
        }
    }

    @Override
    public void testPlanExecutionFinished(TestPlan plan) {
        int ran = executed.getAndSet(0);
        int broken = failed.getAndSet(0);
        evidence.ifPresent(writer -> writer.append(Map.of("executados", ran, "falharam", broken)));
    }

    /** Falha de preparo, limpeza ou fonte de parâmetros: os testes de dentro não podem valer como prova. */
    private void containerFailed(TestIdentifier identifier) {
        if (identifier.getSource().orElse(null) instanceof ClassSource type) {
            evidence.ifPresent(writer -> writer.append(Map.of("teste", type.getClassName() + "#*", "situacao", "falhou")));
        } else {
            each(identifier, "falhou");
        }
    }

    /** Uma linha por método de teste, para as regras de negócio que o citam. */
    private void each(TestIdentifier identifier, String status) {
        if (identifier.getSource().orElse(null) instanceof MethodSource method) {
            evidence.ifPresent(writer -> writer.append(
                    Map.of("teste", method.getClassName() + "#" + method.getMethodName(), "situacao", status)));
        }
    }

    /** As regras do kit são testes dinâmicos: não contam como testes do projeto. */
    static boolean fromKit(String uniqueId) {
        return uniqueId.contains("[test-factory:codeCheck()]");
    }
}

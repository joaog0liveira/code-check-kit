package dev.codecheckkit.gate.core;

import java.util.List;

/** Resultado de uma verificação. {@code evidence} nunca contém segredos nem trechos de código. */
public record CheckResult(String id, Status status, boolean blocking, int warnings, List<String> evidence, String detail,
        List<Finding> findings) {

    public CheckResult {
        evidence = List.copyOf(evidence);
        findings = List.copyOf(findings);
    }

    public CheckResult(String id, Status status, boolean blocking, int warnings, List<String> evidence, String detail) {
        this(id, status, blocking, warnings, evidence, detail, List.of());
    }

    public static CheckResult passed(String id, int warnings) {
        return new CheckResult(id, Status.PASSED, false, warnings, List.of(), "");
    }

    public static CheckResult found(String id, boolean blocking, int warnings, List<String> evidence) {
        return new CheckResult(id, Status.FOUND, blocking, warnings, evidence, "");
    }

    public static CheckResult found(String id, boolean blocking, int warnings, List<String> evidence,
            List<Finding> findings) {
        return new CheckResult(id, Status.FOUND, blocking, warnings, evidence, "", findings);
    }

    public static CheckResult notRun(String id, String detail) {
        return new CheckResult(id, Status.NOT_RUN, true, 0, List.of(), detail);
    }

    public static CheckResult notApplicable(String id, String reason) {
        return new CheckResult(id, Status.NOT_APPLICABLE, false, 0, List.of(), reason);
    }
}

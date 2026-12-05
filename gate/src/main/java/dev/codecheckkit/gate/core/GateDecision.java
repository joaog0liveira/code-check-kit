package dev.codecheckkit.gate.core;

import java.util.List;

/** Decisão final. 0 libera, 1 barra por achado, 2 barra porque algo não foi verificado. */
public record GateDecision(int exitCode, List<CheckResult> results) {

    public static final int OK = 0;
    public static final int BLOCKED_BY_FINDING = 1;
    public static final int BLOCKED_NOT_RUN = 2;
    public static final int CONFIG_ERROR = 3;

    public static GateDecision of(List<CheckResult> results) {
        boolean notRun = results.stream().anyMatch(r -> r.status() == Status.NOT_RUN);
        boolean nothingVerified = results.stream().allMatch(r -> r.status() == Status.NOT_APPLICABLE);
        boolean blocked = results.stream().anyMatch(r -> r.status() == Status.FOUND && r.blocking());
        int exit = notRun || nothingVerified ? BLOCKED_NOT_RUN : blocked ? BLOCKED_BY_FINDING : OK;
        return new GateDecision(exit, List.copyOf(results));
    }
}

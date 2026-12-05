package dev.codecheckkit.gate.process;

public record ProcessOutcome(int exitCode, boolean timedOut, String stdout, String stderr) {}

package dev.codecheckkit.gate.tests;

/** Um caso de teste executado: {@code status} é {@code passou}, {@code falhou} ou {@code pulado}. */
public record TestCaseResult(String type, String name, String status) {}

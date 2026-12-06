package dev.codecheckkit.gate.core;

/**
 * Um achado que pode receber exceção. {@code file} é o arquivo ou, quando não há arquivo, o texto que identifica o
 * achado. {@code message} é exatamente a linha de evidência dele no resumo.
 */
public record Finding(String rule, String file, int line, boolean blocking, String message) {}

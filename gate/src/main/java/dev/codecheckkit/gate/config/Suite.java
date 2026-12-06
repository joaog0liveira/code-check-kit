package dev.codecheckkit.gate.config;

import java.util.List;

/**
 * Uma parte do projeto com seu comando de testes. Sem {@code reports}, a execução é provada pela biblioteca Java
 * do kit; com eles, por relatórios JUnit XML. {@code folder} vazio é a raiz.
 */
public record Suite(String name, String folder, List<String> command, List<String> reports) {}

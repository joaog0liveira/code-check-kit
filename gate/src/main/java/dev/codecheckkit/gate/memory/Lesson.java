package dev.codecheckkit.gate.memory;

/**
 * Uma lição de {@code .codecheck/memoria.md}. {@code type} é {@code contexto}, {@code decisao}, {@code defeito} ou
 * {@code falso-alarme}. {@code pattern} e {@code rule} são nulos quando a lição não virou verificação.
 */
public record Lesson(String id, String title, String type, boolean approved, String pattern, String rule) {}

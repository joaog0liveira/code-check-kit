package dev.codecheckkit.gate.scanners;

import java.util.List;

/** Últimas linhas da saída de erro de uma ferramenta, para explicar uma falha. */
final class Tail {

    private Tail() {}

    static String of(String text) {
        List<String> lines = text.strip().lines().toList();
        return String.join(" | ", lines.subList(Math.max(0, lines.size() - 3), lines.size()))
                .replaceAll("\\p{Cntrl}\\[[0-9;]*m", "");
    }
}

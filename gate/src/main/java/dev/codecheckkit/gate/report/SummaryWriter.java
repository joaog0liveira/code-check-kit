package dev.codecheckkit.gate.report;

import dev.codecheckkit.gate.config.Images;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.GateDecision;
import dev.codecheckkit.gate.core.Mode;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Texto do resumo, igual no terminal e em {@code summary.md}. */
public final class SummaryWriter {

    private static final int MAX_EVIDENCE = 20;

    private SummaryWriter() {}

    public static String render(GateDecision decision, Mode mode, String commit, ZonedDateTime when, Images images,
            List<String> notes) {
        StringBuilder text = new StringBuilder("# Code Check Kit\n\n");
        text.append("- Commit: ").append(commit).append('\n');
        text.append("- Data: ").append(when.truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                .append('\n');
        text.append("- Modo: ").append(mode.label()).append('\n');
        for (String image : List.of(images.gitleaks(), images.semgrep(), images.trivy())) {
            text.append("- Imagem: ").append(image).append('\n');
        }
        for (CheckResult result : decision.results()) {
            text.append("\n## ").append(result.id()).append(": ").append(label(result)).append('\n');
            if (!result.detail().isEmpty()) {
                text.append(result.detail()).append('\n');
            }
            result.evidence().stream().limit(MAX_EVIDENCE)
                    .forEach(line -> text.append("- ").append(line).append('\n'));
            if (result.evidence().size() > MAX_EVIDENCE) {
                text.append("- e mais ").append(result.evidence().size() - MAX_EVIDENCE)
                        .append(" (veja o relatório)\n");
            }
        }
        notes.forEach(note -> text.append("\n").append(note).append('\n'));
        text.append("\nRelatórios das ferramentas: .codecheck/out/\n");
        text.append("Ausência de alertas não garante que o projeto é seguro.\n");
        text.append("\n**Decisão: ").append(decisionLabel(decision.exitCode())).append("**\n");
        return text.toString();
    }

    private static String label(CheckResult result) {
        return switch (result.status()) {
            case PASSED -> "passou" + warnings(result.warnings());
            case FOUND -> "achou" + (result.blocking() ? " (barra)" : " (só avisos)") + warnings(result.warnings());
            case NOT_RUN -> "não rodou (barra)";
            case NOT_APPLICABLE -> "não se aplica";
        };
    }

    private static String warnings(int count) {
        return count == 0 ? "" : ", " + count + (count == 1 ? " aviso" : " avisos");
    }

    private static String decisionLabel(int exitCode) {
        return switch (exitCode) {
            case GateDecision.OK -> "LIBERADO (saída 0)";
            case GateDecision.BLOCKED_BY_FINDING -> "BARRADO por achado (saída 1)";
            default -> "BARRADO porque nem tudo foi verificado (saída 2)";
        };
    }
}

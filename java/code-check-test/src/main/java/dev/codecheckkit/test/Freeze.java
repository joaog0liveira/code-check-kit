package dev.codecheckkit.test;

import dev.codecheckkit.annotations.RuleId;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Violações antigas aceitas, uma por linha em {@code .codecheck/frozen/<regra>.txt}. O arquivo só é escrito
 * quando a pessoa pede ({@code CODECHECK_CONGELAR=1}) e nunca numa execução disparada pelo gate.
 */
final class Freeze {

    private static final String CREATE_VARIABLE = "CODECHECK_CONGELAR";

    private Freeze() {}

    /** As violações que não estavam congeladas. */
    static List<String> remaining(RuleId id, List<String> violations, Path root, Map<String, String> environment) {
        Path file = root.resolve(".codecheck").resolve("frozen").resolve(id.id() + ".txt");
        boolean create = "1".equals(environment.get(CREATE_VARIABLE))
                && !environment.containsKey(EvidenceWriter.OUT_VARIABLE);
        try {
            Set<String> frozen = new LinkedHashSet<>();
            if (Files.isRegularFile(file)) {
                frozen.addAll(Files.readAllLines(file, StandardCharsets.UTF_8));
            } else if (!create) {
                throw new AssertionError("Congelamento ligado, mas falta " + file
                        + ". Crie rodando os testes com CODECHECK_CONGELAR=1 e revise o arquivo antes do commit.");
            }
            if (create) {
                violations.stream().map(Freeze::oneLine).forEach(frozen::add);
                Files.createDirectories(file.getParent());
                Files.write(file, frozen, StandardCharsets.UTF_8);
            }
            return violations.stream().filter(violation -> !frozen.contains(oneLine(violation))).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Não foi possível usar o congelamento em " + file, e);
        }
    }

    private static String oneLine(String violation) {
        return violation.replaceAll("\\R", " ");
    }
}

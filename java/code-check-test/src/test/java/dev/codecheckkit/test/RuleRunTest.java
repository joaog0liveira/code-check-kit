package dev.codecheckkit.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import dev.codecheckkit.annotations.RuleId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RuleRunTest {

    @TempDir
    Path out;

    private static JavaClasses samples(String name) {
        return new ClassFileImporter().importPackages("dev.codecheckkit.test.samples." + name);
    }

    private ProjectConfig config(Map<RuleId, String> disabled) {
        return new ProjectConfig(out, disabled, false, 5, null);
    }

    private Optional<EvidenceWriter> writer() {
        return EvidenceWriter.fromEnvironment(Map.of("CODECHECK_OUT", out.toString()), "padroes");
    }

    private String evidence() throws IOException {
        StringBuilder text = new StringBuilder();
        try (Stream<Path> files = Files.list(out)) {
            for (Path file : files.toList()) {
                text.append(Files.readString(file));
            }
        }
        return text.toString();
    }

    @Test
    void regraAtendidaGravaPassou() throws IOException {
        RuleRun.run(RuleId.FIELD_INJECTION, samples("injection.good"), config(Map.of()), writer());
        assertThat(evidence()).contains("\"regra\":\"injecao-por-campo\"", "\"situacao\":\"passou\"");
    }

    @Test
    void violacaoGravaFalhouEQuebraOTeste() throws IOException {
        assertThatThrownBy(() -> RuleRun.run(RuleId.FIELD_INJECTION, samples("injection.bad"), config(Map.of()), writer()))
                .isInstanceOf(AssertionError.class).hasMessageContaining("porSpring");
        assertThat(evidence()).contains("\"situacao\":\"falhou\"", "porSpring");
    }

    @Test
    void pacoteVazioNaoEhAprovacao() throws IOException {
        assertThatThrownBy(() -> RuleRun.run(RuleId.FIELD_INJECTION, samples("nao.existe"), config(Map.of()), writer()))
                .isInstanceOf(AssertionError.class).hasMessageContaining("Nenhuma classe");
        assertThat(evidence()).contains("\"situacao\":\"sem-classes\"");
    }

    @Test
    void regraDesligadaGravaDesligadaENaoFalha() throws IOException {
        RuleRun.run(RuleId.FIELD_INJECTION, samples("injection.bad"),
                config(Map.of(RuleId.FIELD_INJECTION, "legado")), writer());
        assertThat(evidence()).contains("\"situacao\":\"desligada\"");
    }

    @Test
    void registraOsModulosAnalisados() throws IOException {
        RuleRun.run(RuleId.FIELD_INJECTION, samples("injection.good"), config(Map.of()), writer());
        assertThat(evidence()).contains("\"modulos\":[\"").contains("java/code-check-test\"]");
    }
}

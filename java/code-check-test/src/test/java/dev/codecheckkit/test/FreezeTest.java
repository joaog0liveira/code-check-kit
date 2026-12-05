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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FreezeTest {

    private static final Map<String, String> CREATE = Map.of("CODECHECK_CONGELAR", "1");

    @TempDir
    Path project;

    private static JavaClasses samples(String name) {
        return new ClassFileImporter().importPackages("dev.codecheckkit.test.samples." + name);
    }

    private void run(String samples, Map<String, String> environment) {
        ProjectConfig config = new ProjectConfig(project, Map.of(), true, 5, null);
        RuleRun.run(RuleId.FIELD_INJECTION, samples(samples), config, Optional.empty(), environment);
    }

    private Path store() {
        return project.resolve(".codecheck/frozen/injecao-por-campo.txt");
    }

    @Test
    void semCongelamentoCriadoFalhaPedindoParaCriar() {
        assertThatThrownBy(() -> run("injection.bad", Map.of())).hasMessageContaining("CODECHECK_CONGELAR");
        assertThat(store()).doesNotExist();
    }

    @Test
    void violacaoAntigaPassaENovaFalha() throws IOException {
        run("injection.bad", CREATE);
        run("injection.bad", Map.of());
        String kept = Files.readAllLines(store()).stream().filter(line -> line.contains("porSpring"))
                .findFirst().orElseThrow();
        Files.writeString(store(), kept + "\n");
        assertThatThrownBy(() -> run("injection.bad", Map.of()))
                .hasMessageContaining("porPadrao").hasMessageNotContaining("porSpring é");
    }

    @Test
    void execucaoPeloGateNuncaCriaNemMuda() throws IOException {
        Map<String, String> gate = Map.of("CODECHECK_CONGELAR", "1", "CODECHECK_OUT", project.toString());
        assertThatThrownBy(() -> run("injection.bad", gate)).isInstanceOf(AssertionError.class);
        assertThat(store()).doesNotExist();
        run("injection.bad", CREATE);
        String before = Files.readString(store());
        run("injection.good", gate);
        assertThat(store()).hasContent(before.strip());
    }
}

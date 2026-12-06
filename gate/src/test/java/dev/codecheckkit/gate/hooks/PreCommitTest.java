package dev.codecheckkit.gate.hooks;

import static dev.codecheckkit.gate.support.Repos.git;
import static dev.codecheckkit.gate.support.Repos.init;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PreCommitTest {

    @TempDir
    Path temp;

    private Path project;
    private final Path jar = Path.of("C:/kit/codecheck.jar");

    @BeforeEach
    void repository() throws IOException {
        project = init(temp.resolve("projeto"));
    }

    private Path hook() throws IOException {
        return project.resolve(git(project, "rev-parse", "--git-path", "hooks").strip()).resolve("pre-commit");
    }

    private String install() throws IOException {
        return PreCommit.install(project, jar, new SystemCommandRunner());
    }

    @Test
    void instalaUmHookQueRodaOModoPreparados() throws IOException {
        install();
        String script = Files.readString(hook());
        assertThat(script).startsWith("#!/bin/sh\n").contains("# code-check-kit", "check --modo preparados",
                "\"C:/kit/codecheck.jar\"", "git commit --no-verify").doesNotContain("\r");
        assertThat(script).contains("exit $status");
    }

    @Test
    void naoSobrescreveUmHookQueJaExisteEExplicaComoEncadear() throws IOException {
        Files.createDirectories(hook().getParent());
        Files.writeString(hook(), "#!/bin/sh\necho meu hook\n");
        assertThatThrownBy(this::install).isInstanceOf(ConfigException.class)
                .hasMessageContaining("pre-commit").hasMessageContaining("check --modo preparados")
                .hasMessageContaining("\"C:/kit/codecheck.jar\"");
        assertThat(Files.readString(hook())).isEqualTo("#!/bin/sh\necho meu hook\n");
    }

    @Test
    void reinstalarSubstituiSoOHookDoKit() throws IOException {
        install();
        PreCommit.install(project, Path.of("C:/outro/codecheck.jar"), new SystemCommandRunner());
        assertThat(Files.readString(hook())).contains("C:/outro/codecheck.jar").doesNotContain("C:/kit");
    }

    @Test
    void respeitaOCaminhoDeHooksConfigurado() throws IOException {
        git(project, "config", "core.hooksPath", ".githooks");
        install();
        assertThat(project.resolve(".githooks/pre-commit")).exists();
    }

    @Test
    void foraDeUmRepositorioEErro() {
        Path plain = temp.resolve("solta");
        plain.toFile().mkdirs();
        assertThatThrownBy(() -> PreCommit.install(plain, jar, new SystemCommandRunner()))
                .isInstanceOf(ConfigException.class).hasMessageContaining("Git");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/tmp/$x/codecheck.jar", "/tmp/`x`/codecheck.jar", "C:\\kit\\$(x)\\codecheck.jar"})
    void caminhoDoProgramaComCaracterePerigosoEErro(String path) {
        assertThatThrownBy(() -> PreCommit.install(project, Path.of(path), new SystemCommandRunner()))
                .isInstanceOf(ConfigException.class);
    }

    @Test
    void soAceitaUmJar() {
        assertThatThrownBy(() -> PreCommit.install(project, Path.of("gate/target/classes"), new SystemCommandRunner()))
                .isInstanceOf(ConfigException.class).hasMessageContaining("codecheck.jar");
    }
}

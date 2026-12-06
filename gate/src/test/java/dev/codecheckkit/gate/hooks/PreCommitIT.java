package dev.codecheckkit.gate.hooks;

import static dev.codecheckkit.gate.support.Repos.fakeToken;
import static dev.codecheckkit.gate.support.Repos.git;
import static dev.codecheckkit.gate.support.Repos.init;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codecheckkit.gate.process.SystemCommandRunner;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O hook de verdade, chamado pelo git commit, com o programa e o Docker. */
class PreCommitIT {

    @TempDir
    Path temp;

    private Path installed() throws IOException {
        Path project = init(temp.resolve("projeto"));
        PreCommit.install(project, Path.of("target", "codecheck.jar").toAbsolutePath(), new SystemCommandRunner());
        return project;
    }

    @Test
    void segredoPreparadoBarraOCommitESegredoSoNoDiscoNao() throws IOException {
        Path project = installed();
        write(project, "segredo.txt", "token = " + fakeToken() + "\n");
        write(project, "LEIAME.md", "oi\n");
        git(project, "add", "segredo.txt");
        assertThatThrownBy(() -> git(project, "commit", "-q", "-m", "com segredo"))
                .isInstanceOf(IOException.class).hasMessageContaining("commit barrado");
        assertThat(git(project, "rev-list", "--all", "--count").strip()).isEqualTo("0");

        git(project, "reset", "-q");
        git(project, "add", "LEIAME.md");
        git(project, "commit", "-q", "-m", "sem segredo preparado");
        assertThat(git(project, "rev-list", "--all", "--count").strip()).isEqualTo("1");
        assertThat(git(project, "status", "--porcelain")).contains("?? segredo.txt");
    }
}

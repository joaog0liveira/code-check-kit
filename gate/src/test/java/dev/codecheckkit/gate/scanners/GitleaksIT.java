package dev.codecheckkit.gate.scanners;

import static dev.codecheckkit.gate.support.Repos.commitAll;
import static dev.codecheckkit.gate.support.Repos.fakeToken;
import static dev.codecheckkit.gate.support.Repos.git;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import dev.codecheckkit.gate.support.Contexts;
import dev.codecheckkit.gate.support.Repos;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitleaksIT {

    @TempDir
    Path temp;

    private Path project;
    private final String token = fakeToken();

    @BeforeEach
    void repository() throws IOException {
        project = Repos.init(temp.resolve("projeto"));
        write(project, "README.md", "projeto de teste\n");
    }

    private CheckResult scan(Path dir) throws IOException {
        CheckResult result = new GitleaksScanner().run(Contexts.of(dir, new SystemCommandRunner()));
        assertThat(result.toString()).doesNotContain(token);
        return result;
    }

    private String secretSource() {
        return "class A { String t = \"" + token + "\"; }\n";
    }

    private void assertFound() throws IOException {
        CheckResult result = scan(project);
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
    }

    private void assertPassed() throws IOException {
        CheckResult result = scan(project);
        assertThat(result.status()).as(result.detail() + result.evidence()).isEqualTo(Status.PASSED);
    }

    @Test
    void repositorioLimpoPassa() throws IOException {
        commitAll(project);
        assertPassed();
    }

    @Test
    void repositorioSemCommitsELimpoPassa() throws IOException {
        assertPassed();
    }

    @Test
    void segredoApagadoContinuaNoHistorico() throws IOException {
        write(project, "src/A.java", secretSource());
        commitAll(project);
        Files.delete(project.resolve("src/A.java"));
        commitAll(project);
        assertFound();
    }

    @Test
    void segredoNaoCommitadoEhAchado() throws IOException {
        commitAll(project);
        write(project, "src/Ação Nova.java", secretSource());
        assertFound();
    }

    @Test
    void segredoApenasPreparadoEhAchado() throws IOException {
        commitAll(project);
        write(project, "src/A.java", secretSource());
        git(project, "add", "-A");
        assertFound();
    }

    @Test
    void arquivoIgnoradoPeloGitNaoEntra() throws IOException {
        write(project, ".gitignore", ".env\n");
        commitAll(project);
        write(project, ".env", "GITHUB_TOKEN=" + token + "\n");
        assertPassed();
    }

    @Test
    void comentarioDeSupressaoNaoVale() throws IOException {
        write(project, "src/A.java", "class A { String t = \"" + token + "\"; } // gitleaks:allow\n");
        commitAll(project);
        assertFound();
    }

    @Test
    void configuracaoPermissivaDoProjetoNaoVale() throws IOException {
        write(project, ".gitleaks.toml", "[extend]\nuseDefault = true\n[allowlist]\npaths = ['''.*''']\n");
        write(project, "src/A.java", secretSource());
        commitAll(project);
        assertFound();
    }

    @Test
    void arquivoDeIgnorarDoProjetoNaoVale() throws IOException {
        write(project, "src/A.java", secretSource());
        commitAll(project);
        String commit = git(project, "rev-parse", "HEAD").strip();
        write(project, ".gitleaksignore",
                commit + ":src/A.java:github-pat:1\nsrc/A.java:github-pat:1\n");
        assertFound();
    }

    @Test
    void gitattributesNaoEscondeSegredoCommitado() throws IOException {
        write(project, ".gitattributes", "*.java -diff\n");
        write(project, "src/A.java", secretSource());
        commitAll(project);
        assertFound();
    }

    @Test
    void marcarComoBinarioDepoisNaoEscondeOHistorico() throws IOException {
        write(project, "src/A.java", secretSource());
        commitAll(project);
        write(project, ".gitattributes", "*.java binary\n");
        commitAll(project);
        assertFound();
    }

    @Test
    void cloneRasoNaoConta() throws IOException {
        commitAll(project);
        write(project, "b.txt", "b\n");
        commitAll(project);
        Path clone = temp.resolve("raso");
        git(temp, "clone", "-q", "--depth", "1", project.toUri().toString(), clone.toString());
        assertThat(scan(clone).status()).isEqualTo(Status.NOT_RUN);
    }
}

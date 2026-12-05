package dev.codecheckkit.gate.scanners;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import dev.codecheckkit.gate.support.Contexts;
import dev.codecheckkit.gate.support.Fixtures;
import dev.codecheckkit.gate.support.Repos;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TrivyIT {

    @TempDir
    Path temp;

    private Path project;

    @BeforeEach
    void repository() throws IOException {
        project = Repos.init(temp.resolve("projeto"));
    }

    private CheckResult scan() throws IOException {
        return new TrivyScanner().run(Contexts.of(project, new SystemCommandRunner()));
    }

    @Test
    void dependenciaVulneravelBarraMesmoComTrivyignore() throws IOException {
        Fixtures.copy("trivy/vulneravel", project);
        write(project, ".trivyignore", "CVE-2021-44228\n");
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).anyMatch(line -> line.startsWith("CVE-2021-44228 "));
    }

    @Test
    void projetoLimpoNaoBarra() throws IOException {
        Fixtures.copy("trivy/limpo", project);
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isNotEqualTo(Status.NOT_RUN);
        assertThat(result.blocking()).as(result.evidence().toString()).isFalse();
        assertThat(result.evidence()).contains(
                "dependência não analisada pelo Trivy (provided): jakarta.servlet:jakarta.servlet-api",
                "dependência não analisada pelo Trivy (optional): org.slf4j:slf4j-simple");
    }

    @Test
    void dependenciaQueNaoResolveNaoConta() throws IOException {
        Fixtures.copy("trivy/nao-resolvido", project);
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains("dev.codecheckkit.inexistente:nada");
    }
}

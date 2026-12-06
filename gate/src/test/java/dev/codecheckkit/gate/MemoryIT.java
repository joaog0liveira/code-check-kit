package dev.codecheckkit.gate;

import static dev.codecheckkit.gate.support.Repos.commitAll;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.core.GateDecision;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import dev.codecheckkit.gate.scanners.SemgrepScanner;
import dev.codecheckkit.gate.support.Fixtures;
import dev.codecheckkit.gate.support.Repos;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O que o projeto aprende passa a ser verificado, e só depois de aprovado. */
class MemoryIT {

    @TempDir
    Path temp;

    private GateDecision check(Path project) throws IOException {
        return new Gate(List.of(new SemgrepScanner()), new SystemCommandRunner()).check(project, Mode.QUICK);
    }

    @Test
    void licaoAprovadaBarraOMesmoErroEACorrecaoLibera() throws IOException {
        Path project = Repos.init(temp.resolve("projeto"));
        Fixtures.copy("memoria/projeto", project);
        String approved = Files.readString(project.resolve(".codecheck/memoria.md"));

        write(project, ".codecheck/memoria.md", approved.replace("situacao: aprovada", "situacao: proposta"));
        commitAll(project);
        GateDecision proposed = check(project);
        assertThat(proposed.exitCode()).as(proposed.results().toString()).isEqualTo(GateDecision.OK);
        assertThat(project.resolve(".codecheck/out/summary.md")).content().contains("Lições esperando revisão: M-001");

        write(project, ".codecheck/memoria.md", approved);
        GateDecision barred = check(project);
        assertThat(barred.exitCode()).isEqualTo(GateDecision.BLOCKED_BY_FINDING);
        assertThat(barred.results().getFirst().evidence()).contains("projeto:sem-exit src/Servico.java:3");

        write(project, "src/Servico.java", "class Servico {\n    void parar() {\n        throw new IllegalStateException();\n    }\n}\n");
        commitAll(project);
        assertThat(check(project).exitCode()).isEqualTo(GateDecision.OK);
    }

    @Test
    void regraDoProjetoNaoEnfraqueceOKit() throws IOException {
        Path project = Repos.init(temp.resolve("projeto"));
        Fixtures.copy("semgrep/vulneravel", project);
        Fixtures.copy("memoria/projeto", project);
        write(project, ".codecheck/semgrep/sem-exit.yaml", """
                rules:
                  - id: sql-concatenado
                    languages: [java]
                    severity: INFO
                    message: x
                    pattern: System.exit(...)
                """);
        commitAll(project);
        GateDecision decision = check(project);
        assertThat(decision.exitCode()).isEqualTo(GateDecision.BLOCKED_BY_FINDING);
        assertThat(decision.results().getFirst().evidence()).contains("sql-concatenado PedidoRepository.java:6");
    }
}

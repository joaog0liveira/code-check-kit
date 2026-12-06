package dev.codecheckkit.gate;

import static dev.codecheckkit.gate.support.Repos.commitAll;
import static dev.codecheckkit.gate.support.Repos.git;
import static dev.codecheckkit.gate.support.Repos.init;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.GateDecision;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Um pull request não pode afrouxar a política que vale para ele mesmo. */
class BasePolicyTest {

    @TempDir
    Path temp;

    private Path project;
    private final List<String> called = new ArrayList<>();

    private Scanner trivy() {
        return new Scanner() {
            @Override
            public String id() {
                return "trivy";
            }

            @Override
            public boolean runsIn(Mode mode) {
                return true;
            }

            @Override
            public CheckResult run(ScanContext context) {
                called.add("trivy");
                return CheckResult.passed("trivy", 0);
            }
        };
    }

    @BeforeEach
    void pullRequestQueDesligaATrivy() throws IOException {
        project = init(temp.resolve("projeto"));
        write(project, "LEIAME.md", "x\n");
        write(project, ".codecheck/config.json", "{}");
        commitAll(project);
        git(project, "branch", "-M", "main");
        git(project, "checkout", "-q", "-b", "pr");
        write(project, ".codecheck/config.json", "{\"naoSeAplica\":[{\"verificacao\":\"trivy\",\"motivo\":\"sem dependências\"}]}");
        commitAll(project);
    }

    @Test
    void semBaseValeAConfiguracaoDoPullRequest() throws IOException {
        new Gate(List.of(trivy()), new SystemCommandRunner()).check(project, Mode.QUICK);
        assertThat(called).isEmpty();
    }

    @Test
    void comBaseOGateAindaExecutaAVerificacaoQueOPullRequestDesligou() throws IOException {
        GateDecision decision = new Gate(List.of(trivy()), new SystemCommandRunner()).check(project, Mode.QUICK, "main");
        assertThat(called).containsExactly("trivy");
        assertThat(decision.exitCode()).isEqualTo(GateDecision.OK);
        assertThat(Files.readString(project.resolve(".codecheck/out/summary.md")))
                .contains("lidas da base main", ".codecheck/config.json (alterado)");
    }

    @Test
    void baseInexistenteNaLinhaDeComandoEErroDeConfiguracao() throws IOException {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {"check", "--modo", "rapido", "--projeto", project.toString(), "--base", "naoexiste"},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err));
        assertThat(code).isEqualTo(GateDecision.CONFIG_ERROR);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("naoexiste");
    }
}

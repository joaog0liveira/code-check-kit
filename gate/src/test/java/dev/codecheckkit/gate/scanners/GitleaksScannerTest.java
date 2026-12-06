package dev.codecheckkit.gate.scanners;

import static dev.codecheckkit.gate.support.FakeRunner.exit;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.process.ProcessOutcome;
import dev.codecheckkit.gate.support.Contexts;
import dev.codecheckkit.gate.support.FakeRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitleaksScannerTest {

    private static final String LEAK = """
            [{"RuleID":"github-pat","File":"src/A.java","StartLine":3,"Commit":"0123456789abcdef",
              "Secret":"valor-ficticio","Match":"valor-ficticio"}]""";

    @TempDir
    Path project;

    private boolean shallow;
    private int dockerExit;
    private String report = "[]";
    private String stderr = "";
    private String submodules = "";
    private String untracked = "";

    @BeforeEach
    void repository() throws IOException {
        Files.createDirectories(project.resolve(".git"));
    }

    private ProcessOutcome behave(List<String> command) throws IOException {
        if (command.getFirst().equals("git")) {
            if (command.contains("--is-shallow-repository")) {
                return exit(0, shallow + "\n", "");
            }
            if (command.contains("--verify")) {
                return exit(0, "abc\n", "");
            }
            if (command.contains("--stage")) {
                return exit(0, submodules, "");
            }
            if (command.contains("--others") && !command.contains("--cached")) {
                return exit(0, untracked, "");
            }
            return exit(0, "", "");
        }
        String target = command.get(command.indexOf("--report-path") + 1).replace("/out/", "");
        if (report != null) {
            Files.writeString(project.resolve(".codecheck/out").resolve(target), report);
        }
        return exit(dockerExit, "", stderr);
    }

    private CheckResult scan() throws IOException {
        return new GitleaksScanner().run(Contexts.of(project, new FakeRunner(this::behave)));
    }

    private void assertNotRun(String detail) throws IOException {
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains(detail);
    }

    private CheckResult scanStaged() throws IOException {
        return new GitleaksScanner().run(Contexts.of(project, new FakeRunner(this::behave), Mode.STAGED));
    }

    @Test
    void modoPreparadosSoOlhaOQueVaiNoCommit() throws IOException {
        untracked = "novo.txt\0";
        shallow = true;
        submodules = "160000 abc 0\tsub\0";
        FakeRunner runner = new FakeRunner(this::behave);
        CheckResult result = new GitleaksScanner().run(Contexts.of(project, runner, Mode.STAGED));
        assertThat(result.status()).isEqualTo(Status.PASSED);
        List<String> gitleaks = runner.commands.stream().filter(command -> command.contains("--report-path")).findFirst()
                .orElseThrow();
        assertThat(gitleaks).contains("git", "--staged").noneMatch(argument -> argument.startsWith("--log-opts"));
        assertThat(runner.commands.stream().filter(command -> command.contains("--report-path")).count()).isEqualTo(1);
    }

    @Test
    void modoPreparadosBarraAchadoENaoRodaSemRepositorio() throws IOException {
        dockerExit = 10;
        report = LEAK;
        CheckResult result = scanStaged();
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly("github-pat src/A.java:3 (commit 0123456)");
        Files.delete(project.resolve(".git"));
        assertThat(scanStaged().status()).isEqualTo(Status.NOT_RUN);
    }

    @Test
    void rodaNosDoisModos() {
        assertThat(new GitleaksScanner().runsIn(Mode.STAGED)).isTrue();
        assertThat(new GitleaksScanner().runsIn(Mode.QUICK)).isTrue();
        assertThat(new GitleaksScanner().runsIn(Mode.FULL)).isTrue();
    }

    @Test
    void relatorioVazioComSaidaZeroPassa() throws IOException {
        assertThat(scan().status()).isEqualTo(Status.PASSED);
    }

    @Test
    void achadoBarraSemRevelarOSegredo() throws IOException {
        dockerExit = 10;
        report = LEAK;
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly("github-pat src/A.java:3 (commit 0123456)");
        assertThat(result.toString()).doesNotContain("valor-ficticio");
        assertThat(result.findings()).containsExactly(new dev.codecheckkit.gate.core.Finding("github-pat", "src/A.java", 3, true,
                "github-pat src/A.java:3 (commit 0123456)"));
    }

    @Test
    void saidaERelatorioIncoerentesNaoContam() throws IOException {
        report = LEAK;
        assertNotRun("saída 0");
        dockerExit = 10;
        report = "[]";
        assertNotRun("saída 10");
        dockerExit = 1;
        assertNotRun("saída 1");
    }

    @Test
    void relatorioAusenteOuIlegivelNaoConta() throws IOException {
        report = null;
        assertNotRun("relatório");
        report = "{{";
        assertNotRun("relatório");
    }

    @Test
    void erroNoStderrNaoConta() throws IOException {
        stderr = "10:01PM ERR error=\"stderr is not empty\"\n";
        assertNotRun("erro");
    }

    @Test
    void arquivoDeIgnorarQueNaoEhArquivoComumNaoConta() throws IOException {
        Files.createDirectories(project.resolve(".gitleaksignore"));
        assertNotRun(".gitleaksignore");
    }

    @Test
    void arquivoDeIgnorarComoLinkNaoConta() throws IOException {
        try {
            Files.createSymbolicLink(project.resolve(".gitleaksignore"), Path.of("destino-que-nao-existe"));
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.abort("esta máquina não permite criar links simbólicos");
        }
        assertNotRun(".gitleaksignore");
    }

    @Test
    void submoduloNaoConta() throws IOException {
        submodules = "160000 0123456789012345678901234567890123456789 0\tlibs/outra\0";
        assertNotRun("libs/outra");
    }

    @Test
    void repositorioAninhadoNaoConta() throws IOException {
        untracked = "copiado/\0";
        assertNotRun("copiado/");
    }

    @Test
    void cloneRasoNaoConta() throws IOException {
        shallow = true;
        assertNotRun("fetch-depth: 0");
    }

    @Test
    void semRepositorioOuEmWorktreeNaoConta() throws IOException {
        Files.delete(project.resolve(".git"));
        assertNotRun("repositório Git");
        Files.writeString(project.resolve(".git"), "gitdir: ../outro\n");
        assertNotRun("worktree");
    }
}

package dev.codecheckkit.gate;

import static dev.codecheckkit.gate.support.FakeRunner.exit;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.GateDecision;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Scanner;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.scanners.SemgrepScanner;
import dev.codecheckkit.gate.support.FakeRunner;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GateTest {

    @TempDir
    Path project;

    private final List<String> called = new ArrayList<>();
    private final FakeRunner runner = new FakeRunner(command -> exit(0, "abc123\n", ""));

    private Scanner scanner(String id, boolean quick, Function<ScanContext, CheckResult> behavior) {
        return new Scanner() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public boolean runsIn(Mode mode) {
                return quick || mode == Mode.FULL;
            }

            @Override
            public CheckResult run(ScanContext context) {
                called.add(id);
                return behavior.apply(context);
            }
        };
    }

    private Scanner passing(String id, boolean quick) {
        return scanner(id, quick, context -> CheckResult.passed(id, 0));
    }

    private String summary() throws IOException {
        return Files.readString(project.resolve(".codecheck/out/summary.md"));
    }

    @Test
    void modoRapidoNaoChamaOQueEhSoDoCompleto() throws IOException {
        new Gate(List.of(passing("semgrep", true), passing("trivy", false)), runner).check(project, Mode.QUICK);
        assertThat(called).containsExactly("semgrep");
    }

    @Test
    void falhaDeUmScannerViraNaoRodouEOsOutrosContinuam() throws IOException {
        Scanner broken = scanner("gitleaks", true, context -> {
            throw new IllegalStateException("quebrou");
        });
        GateDecision decision = new Gate(List.of(broken, passing("semgrep", true)), runner).check(project, Mode.FULL);
        assertThat(decision.exitCode()).isEqualTo(2);
        assertThat(decision.results().getFirst().status()).isEqualTo(Status.NOT_RUN);
        assertThat(called).containsExactly("gitleaks", "semgrep");
        assertThat(summary()).contains("não rodou", "quebrou");
    }

    @Test
    void declaradoNaoAplicavelNaoExecuta() throws IOException {
        write(project, ".codecheck/config.json",
                "{\"naoSeAplica\":[{\"verificacao\":\"trivy\",\"motivo\":\"sem dependências\"}]}");
        GateDecision decision = new Gate(List.of(passing("semgrep", true), passing("trivy", false)), runner)
                .check(project, Mode.FULL);
        assertThat(called).containsExactly("semgrep");
        assertThat(decision.exitCode()).isZero();
        assertThat(summary()).contains("não se aplica", "sem dependências");
    }

    @Test
    void relatorioDeExecucaoAnteriorNaoConta() throws IOException {
        write(project, ".codecheck/out/semgrep.json",
                "{\"results\":[],\"errors\":[],\"paths\":{\"scanned\":[\"/src/A.java\"]}}");
        GateDecision decision = new Gate(List.of(new SemgrepScanner()), runner).check(project, Mode.FULL);
        assertThat(decision.exitCode()).isEqualTo(2);
        assertThat(project.resolve(".codecheck/out/.gitignore")).hasContent("*");
    }

    @Test
    void resumoMostraDecisaoEvidenciasELimites() throws IOException {
        List<String> evidence = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            evidence.add("regra arquivo:" + i);
        }
        Scanner found = scanner("semgrep", true, context -> CheckResult.found("semgrep", true, 0, evidence));
        new Gate(List.of(found), runner).check(project, Mode.FULL);
        assertThat(summary())
                .contains("abc123", "completo", "semgrep/semgrep", "achou", "regra arquivo:20", "mais 5", "BARRADO",
                        "Ausência de alertas não garante")
                .doesNotContain("regra arquivo:21");
    }

    @Test
    void naoApagaNadaAtravesDeUmLinkEmCodecheck(@TempDir Path elsewhere) throws Exception {
        write(elsewhere, "out/importante.txt", "nao apagar");
        link(project.resolve(".codecheck"), elsewhere);
        try {
            assertThatThrownBy(() -> new Gate(List.of(passing("semgrep", true)), runner).check(project, Mode.FULL))
                    .isInstanceOf(ConfigException.class).hasMessageContaining(".codecheck");
            assertThat(elsewhere.resolve("out/importante.txt")).exists();
        } finally {
            Files.delete(project.resolve(".codecheck"));
        }
    }

    private static void link(Path link, Path target) throws Exception {
        if (System.getProperty("os.name").startsWith("Windows")) {
            Process process = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).start();
            assertThat(process.waitFor()).isZero();
        } else {
            Files.createSymbolicLink(link, target);
        }
    }

    @Test
    void arquivoDeRegrasMalformadoEhErroDeConfiguracao() throws IOException {
        write(project, ".codecheck/regras.md", "## R-001 — x\n- situacao: confimada\n");
        assertThat(main("check", "--projeto", project.toString())).isEqualTo(3);
    }

    private static int main(String... args) {
        PrintStream sink = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        return Main.run(args, sink, sink);
    }

    @Test
    void usoOuConfiguracaoInvalidaSaiComTres() throws IOException {
        assertThat(main()).isEqualTo(3);
        assertThat(main("limpar")).isEqualTo(3);
        assertThat(main("check", "--modo")).isEqualTo(3);
        assertThat(main("check", "--modo", "tudo")).isEqualTo(3);
        assertThat(main("check", "--projeto", project.resolve("nao-existe").toString())).isEqualTo(3);
        write(project, ".codecheck/config.json", "{{");
        assertThat(main("check", "--projeto", project.toString())).isEqualTo(3);
    }

    @Test
    void resumoMostraLicoesEsperandoRevisao() throws IOException {
        write(project, ".codecheck/memoria.md", "## M-001 — A\n- tipo: contexto\n- situacao: aprovada\n\n"
                + "## M-002 — B\n- tipo: contexto\n- situacao: proposta\n\n## M-003 — C\n- tipo: decisao\n- situacao: proposta\n");
        new Gate(List.of(passing("a", true)), runner).check(project, Mode.QUICK);
        assertThat(project.resolve(".codecheck/out/summary.md")).content()
                .contains("Lições esperando revisão: M-002, M-003");
    }

    @Test
    void semLicoesPendentesOResumoNaoMenciona() throws IOException {
        write(project, ".codecheck/memoria.md", "## M-001 — A\n- tipo: contexto\n- situacao: aprovada\n");
        new Gate(List.of(passing("a", true)), runner).check(project, Mode.QUICK);
        assertThat(project.resolve(".codecheck/out/summary.md")).content().doesNotContain("esperando revisão");
    }

    @Test
    void memoriaMalformadaEhErroDeConfiguracaoNosDoisModos() throws IOException {
        write(project, ".codecheck/memoria.md", "## M-001 — A\n- tipo: contexto\n- situacao: talvez\n");
        // O modo preparados (pre-commit) só olha segredos e nem lê a memória.
        for (Mode mode : new Mode[] {Mode.QUICK, Mode.FULL}) {
            assertThatThrownBy(() -> new Gate(List.of(passing("a", true)), runner).check(project, mode))
                    .isInstanceOf(ConfigException.class).hasMessageContaining("memoria.md");
        }
        assertThat(called).isEmpty();
    }

    private static final java.time.Clock TODAY =
            java.time.Clock.fixed(java.time.Instant.parse("2026-12-06T12:00:00Z"), java.time.ZoneOffset.UTC);

    private Scanner withFinding(String id) {
        return scanner(id, true, context -> CheckResult.found(id, true, 0, List.of("CVE-1 pom.xml:3"),
                List.of(new dev.codecheckkit.gate.core.Finding("CVE-1", "pom.xml", 3, true, "CVE-1 pom.xml:3"))));
    }

    private void waiver(String check, String until) throws IOException {
        write(project, ".codecheck/excecoes.json", "{\"excecoes\":[{\"verificacao\":\"" + check
                + "\",\"regra\":\"CVE-1\",\"arquivo\":\"pom.xml\",\"responsavel\":\"maria\",\"motivo\":\"não usada\","
                + "\"mitigacao\":\"remover\",\"validade\":\"" + until + "\"}]}");
    }

    @Test
    void excecaoValidaLiberaOAchadoEFicaNoResumo() throws IOException {
        waiver("trivy", "2027-03-01");
        GateDecision decision = new Gate(List.of(withFinding("trivy")), runner, TODAY).check(project, Mode.QUICK);
        assertThat(decision.exitCode()).isEqualTo(GateDecision.OK);
        assertThat(summary()).contains("## trivy: passou", "Exceção aplicada: trivy CVE-1 pom.xml", "maria", "2027-03-01");
    }

    @Test
    void excecaoVencidaBarraEDizOResponsavel() throws IOException {
        waiver("trivy", "2026-12-05");
        GateDecision decision = new Gate(List.of(withFinding("trivy")), runner, TODAY).check(project, Mode.QUICK);
        assertThat(decision.exitCode()).isEqualTo(GateDecision.BLOCKED_BY_FINDING);
        assertThat(summary()).contains("exceção vencida em 2026-12-05 (maria)");
    }

    @Test
    void excecaoDeOutraVerificacaoNaoLibera() throws IOException {
        waiver("semgrep", "2027-03-01");
        GateDecision decision = new Gate(List.of(withFinding("trivy")), runner, TODAY).check(project, Mode.QUICK);
        assertThat(decision.exitCode()).isEqualTo(GateDecision.BLOCKED_BY_FINDING);
    }

    @Test
    void excecaoSemAchadoApareceNoResumo() throws IOException {
        waiver("trivy", "2027-03-01");
        new Gate(List.of(passing("trivy", true)), runner, TODAY).check(project, Mode.QUICK);
        assertThat(summary()).contains("Exceção sem achado correspondente, pode ser removida: trivy CVE-1 pom.xml");
    }

    @Test
    void excecaoParaTestesOuArquivoRuimEErroDeConfiguracao() throws IOException {
        waiver("testes", "2027-03-01");
        assertThatThrownBy(() -> new Gate(List.of(passing("a", true)), runner, TODAY).check(project, Mode.QUICK))
                .isInstanceOf(ConfigException.class).hasMessageContaining("excecoes.json");
        assertThat(called).isEmpty();
    }

    @Test
    void naoRodouNaoRecebeExcecao() throws IOException {
        waiver("trivy", "2027-03-01");
        Scanner broken = scanner("trivy", true, context -> CheckResult.notRun("trivy", "Tempo esgotado."));
        GateDecision decision = new Gate(List.of(broken), runner, TODAY).check(project, Mode.QUICK);
        assertThat(decision.exitCode()).isEqualTo(GateDecision.BLOCKED_NOT_RUN);
    }
}

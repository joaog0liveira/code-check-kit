package dev.codecheckkit.gate.tests;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.annotations.RuleId;
import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.process.ProcessOutcome;
import dev.codecheckkit.gate.support.Contexts;
import dev.codecheckkit.gate.support.FakeRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TestStageTest {

    @TempDir
    Path project;

    private int exitCode;
    private boolean timeout;
    private final List<String> patterns = new ArrayList<>();
    private final List<String> queries = new ArrayList<>();
    private String executed = "{\"executados\":3,\"falharam\":0}";
    private final FakeRunner runner = new FakeRunner(this::behave);

    @BeforeEach
    void mavenProject() throws IOException {
        write(project, "pom.xml", "<project/>");
    }

    private ProcessOutcome behave(List<String> command) throws IOException {
        Path out = project.resolve(".codecheck/out");
        if (executed != null) {
            Files.writeString(out.resolve("testes-a.jsonl"), executed + "\n");
        }
        if (!patterns.isEmpty()) {
            Files.writeString(out.resolve("padroes-a.jsonl"), String.join("\n", patterns) + "\n");
        }
        if (!queries.isEmpty()) {
            Files.writeString(out.resolve("consultas-a.jsonl"), String.join("\n", queries) + "\n");
        }
        return new ProcessOutcome(exitCode, timeout, "saida-do-build", "");
    }

    private String analyzed = "";

    private String rule(String id, String status) {
        return "{\"regra\":\"" + id + "\",\"situacao\":\"" + status + "\",\"modulos\":[" + analyzed + "],\"congelado\":false,\"violacoes\":"
                + (status.equals("falhou") ? "[\"ex.A.b faz algo\"]" : "[]") + "}";
    }

    private void allRulesPass() {
        for (RuleId id : RuleId.values()) {
            patterns.add(rule(id.id(), "passou"));
        }
    }

    private static String request(int total, int repeated, String totalLimit, String repeatedLimit) {
        return "{\"requisicao\":\"GET /pedidos\",\"total\":" + total + ",\"maiorRepeticao\":" + repeated
                + ",\"consulta\":\"select ?\",\"limiteTotal\":" + totalLimit + ",\"limiteRepeticao\":" + repeatedLimit + "}";
    }

    private record Results(CheckResult tests, CheckResult patterns, CheckResult queries) {}

    private Results scan() throws IOException {
        ScanContext context = Contexts.of(project, runner);
        TestRun run = new TestRun();
        return new Results(new ProjectTestsScanner(run).run(context), new ArchitectureScanner(run).run(context),
                new QueryScanner(run).run(context));
    }

    @Test
    void rodamSoNoModoCompleto() {
        TestRun run = new TestRun();
        for (var scanner : List.of(new ProjectTestsScanner(run), new ArchitectureScanner(run), new QueryScanner(run))) {
            assertThat(scanner.runsIn(Mode.QUICK)).isFalse();
            assertThat(scanner.runsIn(Mode.FULL)).isTrue();
        }
    }

    @Test
    void tudoVerificadoPassaExecutandoOComandoUmaVez() throws IOException {
        allRulesPass();
        queries.add(request(3, 1, "null", "null"));
        Results results = scan();
        assertThat(results.tests().status()).isEqualTo(Status.PASSED);
        assertThat(results.patterns().status()).as(results.patterns().detail()).isEqualTo(Status.PASSED);
        assertThat(results.queries().status()).as(results.queries().detail()).isEqualTo(Status.PASSED);
        assertThat(runner.commands).hasSize(1);
        assertThat(runner.commands.getFirst()).contains("-B", "verify");
        assertThat(runner.environments.getFirst()).containsEntry("CODECHECK_OUT",
                project.resolve(".codecheck/out").toString()).containsEntry("CODECHECK_CONGELAR", "0");
        assertThat(project.resolve(".codecheck/out/testes.log")).content().contains("saida-do-build");
    }

    @Test
    void saidaZeroSemEvidenciaNaoAprovaPadroesNemConsultas() throws IOException {
        Results results = scan();
        assertThat(results.patterns().status()).isEqualTo(Status.NOT_RUN);
        assertThat(results.queries().status()).isEqualTo(Status.NOT_RUN);
    }

    @Test
    void testesQueFalhamBarram() throws IOException {
        exitCode = 1;
        allRulesPass();
        Results results = scan();
        assertThat(results.tests().status()).isEqualTo(Status.FOUND);
        assertThat(results.tests().blocking()).isTrue();
    }

    @Test
    void falhaSemEvidenciaOuTempoEsgotadoNaoRodou() throws IOException {
        exitCode = 1;
        executed = null;
        assertThat(scan().tests().status()).isEqualTo(Status.NOT_RUN);
        timeout = true;
        allRulesPass();
        Results results = scan();
        assertThat(results.tests().status()).isEqualTo(Status.NOT_RUN);
        assertThat(results.patterns().status()).isEqualTo(Status.NOT_RUN);
    }

    @Test
    void semMavenNemGradleNaoRodou() throws IOException {
        Files.delete(project.resolve("pom.xml"));
        assertThat(scan().tests().detail()).contains("testes");
        assertThat(runner.commands).isEmpty();
    }

    @Test
    void gradleReexecutaOsTestes() throws IOException {
        Files.delete(project.resolve("pom.xml"));
        write(project, "build.gradle.kts", "");
        scan();
        assertThat(runner.commands.getFirst()).contains("test", "--rerun-tasks", "--no-daemon");
    }

    @Test
    void usaOComandoConfiguradoEOWrapperDoProjeto() throws IOException {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        write(project, windows ? "construir.cmd" : "construir", "");
        write(project, ".codecheck/config.json", "{\"testes\":{\"comando\":[\"construir\",\"tudo\"]}}");
        scan();
        assertThat(runner.commands.getFirst()).hasSize(2).last().isEqualTo("tudo");
        assertThat(Path.of(runner.commands.getFirst().getFirst())).isAbsolute().exists();
    }

    @Test
    void regraQueFalhouEmQualquerArquivoBarra() throws IOException {
        allRulesPass();
        patterns.add(rule("injecao-por-campo", "falhou"));
        CheckResult result = scan().patterns();
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly("injecao-por-campo: ex.A.b faz algo");
    }

    @Test
    void regraSemLinhaSemClassesOuIlegivelNaoRodou() throws IOException {
        patterns.add(rule("injecao-por-campo", "passou"));
        assertThat(scan().patterns().detail()).contains("instancia-com-new");
        patterns.clear();
        allRulesPass();
        patterns.add(rule("injecao-por-campo", "sem-classes"));
        assertThat(scan().patterns().status()).isEqualTo(Status.NOT_RUN);
        patterns.clear();
        allRulesPass();
        patterns.add("{{");
        assertThat(scan().patterns().status()).isEqualTo(Status.NOT_RUN);
    }

    @Test
    void desligadaSoValeSeAConfiguracaoDaRaizDesligar() throws IOException {
        for (RuleId id : RuleId.values()) {
            patterns.add(rule(id.id(), id == RuleId.FIELD_INJECTION ? "desligada" : "passou"));
        }
        assertThat(scan().patterns().status()).isEqualTo(Status.NOT_RUN);
        write(project, ".codecheck/config.json",
                "{\"padroes\":{\"desligadas\":[{\"regra\":\"injecao-por-campo\",\"motivo\":\"legado\"}]}}");
        CheckResult result = scan().patterns();
        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(result.detail()).contains("injecao-por-campo", "legado");
    }

    @Test
    void congelamentoSoValeSeAConfiguracaoDaRaizLigar() throws IOException {
        allRulesPass();
        patterns.set(0, patterns.getFirst().replace("\"congelado\":false", "\"congelado\":true"));
        assertThat(scan().patterns().status()).isEqualTo(Status.NOT_RUN);
        write(project, ".codecheck/config.json", "{\"padroes\":{\"congelar\":true}}");
        CheckResult result = scan().patterns();
        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(result.detail()).contains("congelad");
    }

    @Test
    void consultaRepetidaOuTotalAcimaDoLimiteBarra() throws IOException {
        queries.add(request(8, 6, "null", "null"));
        CheckResult result = scan().queries();
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.evidence()).containsExactly("GET /pedidos: mesma consulta 6 vezes (limite 5): select ?");
        queries.clear();
        write(project, ".codecheck/config.json", "{\"consultas\":{\"maxRepetidas\":10,\"maxTotal\":7}}");
        queries.add(request(8, 6, "null", "null"));
        assertThat(scan().queries().evidence()).containsExactly("GET /pedidos: 8 consultas (limite 7)");
    }

    @Test
    void limiteDoTesteTemPrecedencia() throws IOException {
        write(project, ".codecheck/config.json", "{\"consultas\":{\"maxTotal\":7}}");
        queries.add(request(8, 1, "20", "null"));
        CheckResult loosened = scan().queries();
        assertThat(loosened.status()).isEqualTo(Status.PASSED);
        assertThat(loosened.detail()).contains("GET /pedidos", "20", "7");
        queries.clear();
        queries.add(request(8, 6, "20", "1000"));
        assertThat(scan().queries().status()).isEqualTo(Status.FOUND);
        queries.clear();
        queries.add(request(8, 3, "20", "2"));
        assertThat(scan().queries().status()).isEqualTo(Status.FOUND);
        queries.clear();
        queries.add(request(3, 1, "2", "null"));
        assertThat(scan().queries().status()).isEqualTo(Status.FOUND);
    }

    @Test
    void linhaDeConsultaIncompletaNaoRodou() throws IOException {
        queries.add("{\"requisicao\":\"GET /x\"}");
        assertThat(scan().queries().status()).isEqualTo(Status.NOT_RUN);
    }

    @Test
    void saidaZeroSemTesteExecutadoNaoAprova() throws IOException {
        executed = null;
        assertThat(scan().tests().status()).isEqualTo(Status.NOT_RUN);
        executed = "{\"executados\":0,\"falharam\":0}";
        assertThat(scan().tests().status()).isEqualTo(Status.NOT_RUN);
    }

    @Test
    void falhaIgnoradaPeloBuildAindaBarra() throws IOException {
        executed = "{\"executados\":3,\"falharam\":1}";
        CheckResult result = scan().tests();
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
    }

    // 4. Todo módulo com código principal precisa ter sido analisado.
    @Test
    void moduloSemAnaliseNaoRodou() throws IOException {
        write(project, "app/src/main/java/A.java", "class A {}");
        write(project, "outro/src/main/java/B.java", "class B {}");
        analyzed = "\"" + slashes(project.resolve("app")) + "\"";
        allRulesPass();
        CheckResult result = scan().patterns();
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains("outro").doesNotContain("app,");
        patterns.clear();
        analyzed += ",\"" + slashes(project.resolve("outro")) + "\"";
        allRulesPass();
        assertThat(scan().patterns().status()).isEqualTo(Status.PASSED);
    }

    private static String slashes(Path path) {
        return path.toString().replace('\\', '/');
    }

    // 6. Requisições sem nenhuma consulta não provam nada.
    @Test
    void nenhumaConsultaVistaNaoRodou() throws IOException {
        queries.add(request(0, 0, "null", "null"));
        CheckResult result = scan().queries();
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains("nenhuma consulta");
    }
}

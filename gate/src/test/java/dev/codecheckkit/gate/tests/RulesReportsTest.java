package dev.codecheckkit.gate.tests;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.process.ProcessOutcome;
import dev.codecheckkit.gate.support.Contexts;
import dev.codecheckkit.gate.support.FakeRunner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RulesReportsTest {

    @TempDir
    Path project;

    private final Map<String, String> reports = new HashMap<>();

    private static String passed(String type, String name) {
        return "<testcase classname='" + type + "' name='" + name + "'/>";
    }

    private static String failed(String type, String name) {
        return "<testcase classname='" + type + "' name='" + name + "'><failure/></testcase>";
    }

    private CheckResult rule(String test, String... cases) throws IOException {
        reports.put("um", String.join("", cases));
        return scan(test, "{'nome':'a','comando':['um'],'relatorios':['um.xml']}");
    }

    private CheckResult scan(String test, String suites) throws IOException {
        write(project, ".codecheck/config.json", ("{'testes':{'suites':[" + suites + "]}}").replace('\'', '"'));
        write(project, ".codecheck/regras.md", "## R-001 — regra\n\n- situacao: confirmada\n- teste: " + test + "\n");
        FakeRunner runner = new FakeRunner(command -> {
            String cases = reports.get(command.getFirst());
            if (cases != null) {
                write(project, command.getFirst() + ".xml", "<testsuite>" + cases + "</testsuite>");
            }
            return new ProcessOutcome(0, false, "", "");
        });
        return new RulesScanner(new TestRun()).run(Contexts.of(project, runner));
    }

    private static void assertProven(CheckResult result) {
        assertThat(result.status()).as(result.detail() + result.evidence()).isEqualTo(Status.PASSED);
    }

    private static void assertBars(CheckResult result, String fragment) {
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).anyMatch(line -> line.contains(fragment));
    }

    @Test
    void classeEMetodoCasamPeloFinalDoNomeDaClasse() throws IOException {
        assertProven(rule("PedidoTests#Soma", passed("Loja.Tests.PedidoTests", "Soma")));
        assertProven(rule("TestPedido#test_total", passed("tests.test_pedido.TestPedido", "test_total")));
        assertBars(rule("Tests#Soma", passed("Loja.PedidoTests", "Soma")), "não rodou");
    }

    @Test
    void parametrizadosPrecisamPassarTodos() throws IOException {
        assertProven(rule("a.B#negativo", passed("a.B", "negativo(int)[1]"), passed("a.B", "negativo[x]")));
        assertBars(rule("a.B#negativo", passed("a.B", "negativo(int)[1]"), failed("a.B", "negativo(int)[2]")),
                "falhou");
        assertBars(rule("a.B#nega", passed("a.B", "negativo")), "não rodou");
    }

    @Test
    void entreAspasExigeONomeIgual() throws IOException {
        String file = "src/pedido.test.ts";
        assertProven(rule("\"pedido.test.ts#soma itens, sem taxa #1\"", passed(file, "soma itens, sem taxa #1")));
        assertProven(rule("\"src\\pedido.test.ts#soma (com taxa)\"", passed("x\\src\\pedido.test.ts", "soma (com taxa)")));
        assertBars(rule("\"pedido.test.ts#soma\"", passed(file, "soma (com taxa)")), "não rodou");
    }

    @Test
    void casoSemNomeQuePassouNaoProvaNada() throws IOException {
        assertBars(rule("a.B#soma", passed("a.B", "")), "não rodou");
        assertBars(rule("a.B#soma", "<testcase classname='a.B' name=''><skipped/></testcase>", passed("a.C", "outro")),
                "não rodou");
    }

    @Test
    void outroTesteComSufixoSeparadoNaoProva() throws IOException {
        assertBars(rule("a.B#calcula", passed("a.B", "calcula (cenário antigo)")), "não rodou");
        assertBars(rule("a.B#calcula", passed("a.B", "calcula [antigo]")), "não rodou");
    }

    @Test
    void falhaDaClasseInteiraValeParaOMetodo() throws IOException {
        assertBars(rule("a.B#soma", passed("a.B", "soma"), failed("a.B", "")), "falhou");
    }

    @Test
    void mesmoTesteEmDuasSuitesComUmaFalhaBarra() throws IOException {
        reports.put("um", passed("a.B", "soma"));
        reports.put("dois", failed("a.B", "soma"));
        assertBars(scan("a.B#soma", "{'nome':'a','comando':['um'],'relatorios':['um.xml']},"
                + "{'nome':'b','comando':['dois'],'relatorios':['dois.xml']}"), "falhou");
    }

    @Test
    void suiteSemProvaNaoDeixaARegraPassar() throws IOException {
        reports.put("um", passed("a.B", "soma"));
        CheckResult result = scan("a.B#soma", "{'nome':'a','comando':['um'],'relatorios':['um.xml']},"
                + "{'nome':'b','comando':['dois'],'relatorios':['dois.xml']}");
        assertThat(result.status()).as(result.evidence().toString()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains("Suíte b");
    }

    @Test
    void testeAusenteMostraNomesParecidos() throws IOException {
        CheckResult result = rule("a.B#sumiu", passed("a.B", "um"), passed("a.B", "dois"), passed("a.B", "tres"),
                passed("a.B", "quatro"), passed("a.C", "outro"));
        assertBars(result, "nessa classe há: um, dois, tres");
        assertThat(result.evidence().getFirst()).doesNotContain("quatro", "outro");
    }
}

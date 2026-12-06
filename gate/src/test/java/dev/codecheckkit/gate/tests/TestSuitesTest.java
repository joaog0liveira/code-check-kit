package dev.codecheckkit.gate.tests;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.ScanContext;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.process.ProcessOutcome;
import dev.codecheckkit.gate.support.Contexts;
import dev.codecheckkit.gate.support.FakeRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TestSuitesTest {

    private static final String PASSED = "<testsuite><testcase classname='a' name='ok'/></testsuite>";
    private static final String FAILED =
            "<testsuite><testcase classname='a' name='quebrado'><failure/></testcase></testsuite>";
    private static final String SKIPPED =
            "<testsuite><testcase classname='a' name='x'><skipped/></testcase></testsuite>";

    @TempDir
    Path project;

    /** O que cada comando (pelo primeiro argumento) grava e com que saída termina. */
    private final Map<String, String> reports = new HashMap<>();
    private final Map<String, Integer> exits = new HashMap<>();
    private final List<Path> folders = new ArrayList<>();
    private final FakeRunner runner = new FakeRunner(command -> {
        String key = command.getFirst();
        String report = reports.get(key);
        if (report != null) {
            write(project, report.substring(0, report.indexOf('|')), report.substring(report.indexOf('|') + 1));
        }
        return new ProcessOutcome(exits.getOrDefault(key, 0), false, "saida-de-" + key, "");
    });

    private void config(String suites) throws IOException {
        write(project, ".codecheck/config.json", ("{'testes':{'suites':[" + suites + "]}}").replace('\'', '"'));
        Files.createDirectories(project.resolve("api"));
        Files.createDirectories(project.resolve("web"));
    }

    private void twoSuites() throws IOException {
        config("{'nome':'api','pasta':'api','comando':['um'],'relatorios':['out/*.xml']},"
                + "{'nome':'web','pasta':'web','comando':['dois'],'relatorios':['**/junit.xml']}");
        reports.put("um", "api/out/r.xml|" + PASSED);
        reports.put("dois", "web/junit.xml|" + PASSED);
    }

    private CheckResult scan() throws IOException {
        ScanContext context = Contexts.of(project, runner);
        return new ProjectTestsScanner(new TestRun()).run(context);
    }

    private void assertNotRun(String... fragments) throws IOException {
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail() + result.evidence()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains(fragments);
    }

    @Test
    void duasSuitesComRelatorioPassam() throws IOException {
        twoSuites();
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.PASSED);
        assertThat(result.detail()).contains("2 testes executados");
        assertThat(runner.commands).hasSize(2);
        assertThat(runner.directories).containsExactly(project.resolve("api"), project.resolve("web"));
        assertThat(project.resolve(".codecheck/out/testes.log")).content().contains("saida-de-um", "saida-de-dois");
    }

    @Test
    void relatorioAntigoNaoConta() throws IOException {
        twoSuites();
        write(project, "web/junit.xml", PASSED);
        reports.remove("dois");
        assertNotRun("web", "relatório novo");
    }

    @Test
    void relatorioRegravadoConta() throws IOException {
        twoSuites();
        write(project, "web/junit.xml", "<testsuite/>");
        assertThat(scan().status()).isEqualTo(Status.PASSED);
    }

    @Test
    void suiteSoComTestesPuladosNaoConta() throws IOException {
        twoSuites();
        reports.put("dois", "web/junit.xml|" + SKIPPED);
        assertNotRun("web", "nenhum teste");
    }

    @Test
    void relatorioIlegivelNaoConta() throws IOException {
        twoSuites();
        reports.put("dois", "web/junit.xml|<testsuite");
        assertNotRun("web", "ilegível");
    }

    @Test
    void falhaNoRelatorioBarraMesmoComSaidaZero() throws IOException {
        twoSuites();
        reports.put("um", "api/out/r.xml|" + FAILED);
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).anyMatch(line -> line.contains("a#quebrado"));
    }

    @Test
    void saidaDiferenteDeZeroBarraEAsOutrasSuitesAindaRodam() throws IOException {
        twoSuites();
        exits.put("um", 1);
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(runner.commands).hasSize(2);
    }

    @Test
    void suiteSemRelatorioExigeEvidenciaDaBiblioteca() throws IOException {
        config("{'nome':'api','pasta':'api','comando':['um'],'relatorios':['out/*.xml']},"
                + "{'nome':'java','comando':['dois']}");
        reports.put("um", "api/out/r.xml|" + PASSED);
        assertNotRun("java", "biblioteca");
        reports.put("dois", ".codecheck/out/testes-x.jsonl|{\"executados\":2,\"falharam\":0}\n");
        assertThat(scan().detail()).contains("3 testes executados");
    }

    @Test
    void pastaInexistenteNaoConta() throws IOException {
        config("{'nome':'api','pasta':'sumiu','comando':['um']}");
        assertNotRun("api", "sumiu");
    }
}

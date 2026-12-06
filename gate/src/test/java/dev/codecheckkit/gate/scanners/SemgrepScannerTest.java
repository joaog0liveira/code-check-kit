package dev.codecheckkit.gate.scanners;

import static dev.codecheckkit.gate.support.FakeRunner.exit;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.support.Contexts;
import dev.codecheckkit.gate.support.FakeRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SemgrepScannerTest {

    @TempDir
    Path project;

    private static String result(String rule, String severity) {
        return "{\"check_id\":\"rules." + rule + "\",\"path\":\"/src/A.java\",\"start\":{\"line\":4},"
                + "\"extra\":{\"severity\":\"" + severity + "\",\"lines\":\"trecho-do-codigo\"}}";
    }

    private static String report(String results, String errors, String scanned) {
        return "{\"results\":[" + results + "],\"errors\":[" + errors + "],\"paths\":{\"scanned\":[" + scanned + "]}}";
    }

    private CheckResult scan(int code, String json) throws IOException {
        return new SemgrepScanner().run(Contexts.of(project, new FakeRunner(command -> {
            if (json != null) {
                Files.writeString(project.resolve(".codecheck/out/semgrep.json"), json);
            }
            return exit(code, "", "");
        })));
    }

    private void assertNotRun(int code, String json, String detail) throws IOException {
        CheckResult result = scan(code, json);
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains(detail);
    }

    @Test
    void rodaNosDoisModos() {
        assertThat(new SemgrepScanner().runsIn(Mode.QUICK)).isTrue();
        assertThat(new SemgrepScanner().runsIn(Mode.FULL)).isTrue();
    }

    @Test
    void semResultadosPassa() throws IOException {
        assertThat(scan(0, report("", "", "\"/src/A.java\"")).status()).isEqualTo(Status.PASSED);
    }

    @Test
    void erroBarraSemCopiarOCodigo() throws IOException {
        CheckResult result = scan(1, report(result("sql-concatenado", "ERROR"), "", "\"/src/A.java\""));
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly("sql-concatenado A.java:4");
        assertThat(result.toString()).doesNotContain("trecho-do-codigo");
        assertThat(result.findings()).containsExactly(new dev.codecheckkit.gate.core.Finding("sql-concatenado", "A.java", 4, true,
                "sql-concatenado A.java:4"));
    }

    @Test
    void avisoNaoViraAchadoEstruturado() throws IOException {
        assertThat(scan(1, report(result("dado-sensivel-em-log", "WARNING"), "", "\"/src/A.java\"")).findings()).isEmpty();
    }

    @Test
    void linguagemSemRegraDoKitApareceComoNaoAnalisada() throws IOException {
        write(project, "A.java", "class A {}");
        write(project, "api/B.cs", "class B {}");
        write(project, "api/C.cs", "class C {}");
        write(project, "web/app.ts", "export {}");
        write(project, "README.md", "x");
        CheckResult result = scan(0, report("", "", "\"/src/A.java\""));
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isFalse();
        assertThat(result.evidence()).containsExactly(
                "código não analisado pelo kit, em C#: 2 arquivo(s)",
                "código não analisado pelo kit, em TypeScript: 1 arquivo(s)");
    }

    @Test
    void passarNaoSignificaMaisDoQueAsRegrasDoKit() throws IOException {
        String detail = "Analisado só com as regras do kit: SQL concatenado e dado sensível em log.";
        assertThat(scan(0, report("", "", "\"/src/A.java\"")).detail()).isEqualTo(detail);
        assertThat(scan(1, report(result("sql-concatenado", "ERROR"), "", "\"/src/A.java\"")).detail())
                .isEqualTo(detail);
    }

    @Test
    void somenteAvisoNaoBarra() throws IOException {
        CheckResult result = scan(1, report(result("dado-sensivel-em-log", "WARNING"), "", "\"/src/A.java\""));
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isFalse();
        assertThat(result.warnings()).isEqualTo(1);
        assertThat(result.evidence()).containsExactly("dado-sensivel-em-log A.java:4");
    }

    @Test
    void saidasDesconhecidasNaoContam() throws IOException {
        assertNotRun(2, report("", "", "\"/src/A.java\""), "saída 2");
        assertNotRun(7, report("", "", "\"/src/A.java\""), "saída 7");
        assertNotRun(1, report("", "", "\"/src/A.java\""), "saída 1");
    }

    @Test
    void arquivoNaoInterpretadoNaoConta() throws IOException {
        assertNotRun(0, report("", "{\"level\":\"warn\",\"path\":\"/src/B.java\"}", "\"/src/A.java\""), "B.java");
    }

    @Test
    void nadaAnalisadoOuSemRelatorioNaoConta() throws IOException {
        assertNotRun(0, report("", "", ""), "nenhum arquivo");
        Files.deleteIfExists(project.resolve(".codecheck/out/semgrep.json"));
        assertNotRun(0, null, "relatório");
    }

    private static String error(String type, String path) {
        return "{\"type\":" + type + ",\"level\":\"warn\",\"path\":\"" + path + "\"}";
    }

    private static final String PARTIAL = "[\"PartialParsing\",[]]";

    @Test
    void arquivoNaoLidoForaDoJavaViraAviso() throws IOException {
        for (String type : new String[] {PARTIAL, "\"Syntax error\"", "\"Timeout\"", "\"Lexical error\""}) {
            CheckResult result = scan(0, report("", error(type, "/src/api/B.cs") + "," + error(type, "/src/api/B.cs"),
                    "\"/src/A.java\",\"/src/api/B.cs\""));
            assertThat(result.status()).as(type + result.detail()).isEqualTo(Status.FOUND);
            assertThat(result.blocking()).isFalse();
            assertThat(result.warnings()).isEqualTo(1);
            assertThat(result.evidence()).containsExactly("não lido por inteiro pelo Semgrep: api/B.cs");
        }
    }

    @Test
    void achadoEmOutroArquivoContinuaBarrando() throws IOException {
        CheckResult result = scan(1, report(result("sql-concatenado", "ERROR"), error(PARTIAL, "/src/B.ts"),
                "\"/src/A.java\",\"/src/B.ts\""));
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly("sql-concatenado A.java:4", "não lido por inteiro pelo Semgrep: B.ts");
    }

    @Test
    void javaNaoLidoOutroErroOuNadaLidoContinuaSemContar() throws IOException {
        String scanned = "\"/src/A.java\",\"/src/B.cs\"";
        assertNotRun(0, report("", error(PARTIAL, "/src/A.java"), scanned), "A.java");
        assertNotRun(0, report("", error(PARTIAL, "/src/B.cs") + "," + error(PARTIAL, "/src/A.java"), scanned), "A.java");
        assertNotRun(0, report("", error("\"Out of memory\"", "/src/B.cs"), scanned), "B.cs");
        assertNotRun(0, report("", error(PARTIAL, "/rules/x.yaml"), scanned), "incompleta");
        assertNotRun(0, report("", "{\"type\":\"Syntax error\"}", scanned), "incompleta");
        assertNotRun(0, report("", error(PARTIAL, "/src/B.cs"), "\"/src/B.cs\""), "nenhum arquivo por inteiro");
    }
}

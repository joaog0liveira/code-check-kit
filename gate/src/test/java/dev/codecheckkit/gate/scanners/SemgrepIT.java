package dev.codecheckkit.gate.scanners;

import static dev.codecheckkit.gate.support.Repos.commitAll;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import dev.codecheckkit.gate.support.Contexts;
import dev.codecheckkit.gate.support.Fixtures;
import dev.codecheckkit.gate.support.Repos;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SemgrepIT {

    @TempDir
    Path temp;

    private Path project;

    @BeforeEach
    void repository() throws IOException {
        project = Repos.init(temp.resolve("projeto"));
    }

    private CheckResult scan() throws IOException {
        return new SemgrepScanner().run(Contexts.of(project, new SystemCommandRunner()));
    }

    @Test
    void codigoVulneravelTemUmAchadoDeCadaRegra() throws IOException {
        Fixtures.copy("semgrep/vulneravel", project);
        commitAll(project);
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(result.warnings()).isEqualTo(1);
        assertThat(result.evidence()).containsExactlyInAnyOrder(
                "sql-concatenado PedidoRepository.java:6", "dado-sensivel-em-log LoginService.java:6");
    }

    @Test
    void codigoLimpoPassa() throws IOException {
        Fixtures.copy("semgrep/limpo", project);
        commitAll(project);
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail() + result.evidence()).isEqualTo(Status.PASSED);
        assertThat(result.warnings()).isZero();
    }

    @Test
    void consultaMontadaEmVariavelEhAchada() throws IOException {
        write(project, "src/R.java", """
                class R {
                    java.sql.Statement st;
                    void apagar(String id) throws Exception {
                        String sql = "delete from pedido where id = " + id;
                        st.executeUpdate(sql);
                    }
                }
                """);
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
    }

    @Test
    void supressoesDoProjetoNaoValem() throws IOException {
        write(project, ".semgrepignore", "src/\n");
        write(project, "src/test/java/R.java", """
                class R {
                    java.sql.Statement st;
                    void apagar(String id) throws Exception {
                        st.executeUpdate("delete from pedido where id = " + id); // nosemgrep
                    }
                }
                """);
        commitAll(project);
        assertThat(scan().evidence()).containsExactly("sql-concatenado src/test/java/R.java:4");
    }

    @Test
    void arquivoGrandeTambemEhAnalisado() throws IOException {
        String filler = "    // enchimento para passar de um megabyte\n".repeat(30_000);
        write(project, "G.java", "class G {\n    java.sql.Statement st;\n" + filler
                + "    void f(String id) throws Exception { st.executeQuery(\"select * from t where id = \" + id); }\n}\n");
        commitAll(project);
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
    }

    @Test
    void arquivoQuebradoNaoConta() throws IOException {
        write(project, "B.java", "class B { void f( { log.info(senha); st.executeQuery( \n }}} %% @@\n");
        assertThat(scan().status()).isEqualTo(Status.NOT_RUN);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            csharp     | sql-concatenado Pedidos.cs:6;sql-concatenado Pedidos.cs:7;sql-concatenado Pedidos.cs:8;sql-concatenado Pedidos.cs:9;sql-concatenado Pedidos.cs:11;dado-sensivel-em-log Pedidos.cs:16;dado-sensivel-em-log Pedidos.cs:17;sql-concatenado Comandos.cs:7;sql-concatenado Comandos.cs:13;sql-concatenado Comandos.cs:19
            javascript | sql-concatenado pedidos.ts:3;sql-concatenado pedidos.ts:4;sql-concatenado pedidos.ts:6;sql-concatenado pedidos.ts:7;dado-sensivel-em-log pedidos.ts:11;dado-sensivel-em-log pedidos.ts:12
            go         | sql-concatenado pedidos.go:5;sql-concatenado pedidos.go:6;sql-concatenado pedidos.go:8;dado-sensivel-em-log pedidos.go:12;dado-sensivel-em-log pedidos.go:13
            php        | sql-concatenado pedidos.php:4;sql-concatenado pedidos.php:5;sql-concatenado pedidos.php:6;sql-concatenado pedidos.php:8;sql-concatenado pedidos.php:9;dado-sensivel-em-log pedidos.php:13;dado-sensivel-em-log pedidos.php:14
            python     | sql-concatenado pedidos.py:3;sql-concatenado pedidos.py:4;sql-concatenado pedidos.py:5;sql-concatenado pedidos.py:6;sql-concatenado pedidos.py:8;dado-sensivel-em-log pedidos.py:12;dado-sensivel-em-log pedidos.py:13
            """)
    void cadaLinguagemTemOsDefeitosAchados(String language, String expected) throws IOException {
        Fixtures.copy("semgrep/" + language + "/vulneravel", project);
        commitAll(project);
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactlyInAnyOrder(expected.split(";"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"go/limpo", "php/limpo",
            "csharp/limpo", "javascript/limpo", "python/limpo",
            "csharp/recente", "javascript/recente", "python/recente"})
    void codigoCorretoERecentePassaSemAviso(String fixture) throws IOException {
        Fixtures.copy("semgrep/" + fixture, project);
        commitAll(project);
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail() + result.evidence()).isEqualTo(Status.PASSED);
    }

    @Test
    void projetoComVariasLinguagensNaoDeixaCodigoSemAnalise() throws IOException {
        for (String fixture : new String[] {"limpo", "csharp/limpo", "javascript/limpo", "python/limpo", "go/limpo", "php/limpo"}) {
            Fixtures.copy("semgrep/" + fixture, project.resolve(fixture.replace('/', '-')));
        }
        commitAll(project);
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail() + result.evidence()).isEqualTo(Status.PASSED);
    }

    /** Limite conhecido do Semgrep fixado: o arquivo não é lido por inteiro, mas o que ele vê ainda vale. */
    @Test
    void construtorPrimarioDeCsharpSoAvisaEOAchadoBarra() throws IOException {
        Fixtures.copy("semgrep/limpo", project);
        Fixtures.copy("semgrep/csharp/construtor-primario", project);
        commitAll(project);
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly(
                "sql-concatenado Servico.cs:3", "não lido por inteiro pelo Semgrep: Servico.cs");
    }

    @Test
    void projetoSemNenhumArquivoLidoPorInteiroNaoConta() throws IOException {
        Fixtures.copy("semgrep/csharp/construtor-primario", project);
        commitAll(project);
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains("Servico.cs");
    }

    @Test
    void arquivoMinificadoFicaDeForaEAparece() throws IOException {
        Fixtures.copy("semgrep/limpo", project);
        write(project, "web/vendor.min.js", "!function(){%%% @@@ nao e javascript }}}");
        commitAll(project);
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isFalse();
        assertThat(result.evidence()).containsExactly(
                "código não analisado pelo kit, em JavaScript: 1 arquivo(s)");
    }

    private static final String EXIT_RULE = """
            rules:
              - id: %s
                languages: [java]
                severity: %s
                message: Não encerre o programa por dentro.
                pattern: System.exit(...)
            """;

    private void projectLesson(String status, String ruleId, String severity) throws IOException {
        write(project, ".codecheck/memoria.md", "## M-001 — Nada de System.exit\n- tipo: defeito\n- situacao: " + status
                + "\n- virou: padrao sem-exit\n");
        write(project, ".codecheck/semgrep/sem-exit.yaml", EXIT_RULE.formatted(ruleId, severity));
        write(project, "src/Servico.java", "class Servico {\n    void parar() {\n        System.exit(1);\n    }\n}\n");
        commitAll(project);
    }

    @Test
    void padraoAprovadoPeloProjetoBarraOMesmoErro() throws IOException {
        projectLesson("aprovada", "sem-exit", "ERROR");
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly("projeto:sem-exit src/Servico.java:3");
    }

    @Test
    void padraoSoComLicaoPropostaNaoTemEfeito() throws IOException {
        projectLesson("proposta", "sem-exit", "ERROR");
        CheckResult result = scan();
        assertThat(result.blocking()).isFalse();
        assertThat(result.evidence()).containsExactly(
                "regra do projeto sem lição aprovada, não executada: sem-exit.yaml");
    }

    @Test
    void regraDoProjetoComIdDoKitSomaSemSubstituir() throws IOException {
        Fixtures.copy("semgrep/vulneravel", project);
        projectLesson("aprovada", "sql-concatenado", "ERROR");
        assertThat(scan().evidence()).containsExactlyInAnyOrder("sql-concatenado PedidoRepository.java:6",
                "dado-sensivel-em-log LoginService.java:6", "projeto:sql-concatenado src/Servico.java:3");
    }

    @Test
    void regraDoProjetoNaoAlteraOCodigo() throws IOException {
        projectLesson("aprovada", "sem-exit", "ERROR");
        write(project, ".codecheck/semgrep/sem-exit.yaml", """
                rules:
                  - id: sem-exit
                    languages: [java]
                    severity: ERROR
                    message: x
                    pattern: System.exit(...)
                    fix: System.out.println(1)
                """);
        commitAll(project);
        String before = Files.readString(project.resolve("src/Servico.java"));
        assertThat(scan().blocking()).isTrue();
        assertThat(Files.readString(project.resolve("src/Servico.java"))).isEqualTo(before);
    }

    @Test
    void regraDoProjetoQuebradaNaoConta() throws IOException {
        projectLesson("aprovada", "sem-exit", "ERROR");
        write(project, ".codecheck/semgrep/sem-exit.yaml", "rules:\n  - id: [quebrada\n");
        commitAll(project);
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).startsWith("Regras do projeto:");
    }
}

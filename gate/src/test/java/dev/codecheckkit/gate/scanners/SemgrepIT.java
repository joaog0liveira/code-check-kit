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
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
}

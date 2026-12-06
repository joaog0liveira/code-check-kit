package dev.codecheckkit.gate.policy;

import static dev.codecheckkit.gate.support.Repos.commitAll;
import static dev.codecheckkit.gate.support.Repos.git;
import static dev.codecheckkit.gate.support.Repos.init;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PolicySourceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 6);
    private static final String WAIVER = "{\"excecoes\":[{\"verificacao\":\"trivy\",\"regra\":\"CVE-1\",\"arquivo\":\"pom.xml\","
            + "\"responsavel\":\"maria\",\"motivo\":\"x\",\"mitigacao\":\"y\",\"validade\":\"2027-03-01\"}]}";

    @TempDir
    Path temp;

    private Path project;

    @BeforeEach
    void baseCommit() throws IOException {
        project = init(temp.resolve("projeto"));
        write(project, ".codecheck/config.json", "{\"consultas\":{\"maxRepetidas\":5}}");
        write(project, ".codecheck/regras.md", """
                ## R-001 — Preço no servidor

                - situacao: confirmada
                - teste: PrecoTest#a

                ## R-002 — Só o dono vê

                - situacao: confirmada
                - teste: DonoTest#b
                """);
        write(project, ".codecheck/memoria.md", "## M-001 — Algo\n- tipo: defeito\n- situacao: aprovada\n");
        write(project, "src/A.java", "class A {}\n");
        commitAll(project);
        git(project, "branch", "-M", "main");
        git(project, "checkout", "-q", "-b", "pr");
    }

    private PolicySource.Policy fromBase(String ref) throws IOException {
        return PolicySource.fromBase(project, new SystemCommandRunner(), ref, TODAY);
    }

    private void loosen() throws IOException {
        write(project, ".codecheck/config.json", "{\"naoSeAplica\":[{\"verificacao\":\"trivy\",\"motivo\":\"x\"}]}");
        write(project, ".codecheck/excecoes.json", WAIVER);
        write(project, ".codecheck/regras.md", """
                ## R-001 — Preço no servidor

                - situacao: rascunho
                - teste: PrecoTest#a
                """);
        write(project, ".codecheck/memoria.md", "## M-001 — Algo\n- tipo: defeito\n- situacao: proposta\n");
        write(project, ".semgrepignore", "src/\n");
        write(project, ".github/workflows/ci.yml", "name: ci\n");
        write(project, ".codecheck/semgrep/x.yaml", "rules: []\n");
        write(project, "src/A.java", "class A {\n    @PublicEndpoint(\"x\") void f() {}\n    @MaxQueries(50) void g() {}\n}\n");
        write(project, "src/B.java", "class B {\n    @PublicEndpoint(\"y\") void f() {}\n}\n");
        commitAll(project);
    }

    @Test
    void configuracaoEExcecoesDoPullRequestNaoValem() throws IOException {
        loosen();
        PolicySource.Policy policy = fromBase("main");
        assertThat(policy.config().notApplicable()).isEmpty();
        assertThat(policy.waivers().all()).isEmpty();
        assertThat(policy.notes().getFirst()).contains("lidas da base main");
        assertThat(PolicySource.local(project, TODAY).config().notApplicable()).containsKey("trivy");
        assertThat(PolicySource.local(project, TODAY).waivers().all()).hasSize(1);
    }

    @Test
    void cadaTipoDeAfrouxamentoApareceNoResumo() throws IOException {
        loosen();
        String note = fromBase("main").notes().get(1);
        assertThat(note).contains("Mudanças na política desde main",
                ".codecheck/config.json (alterado)", ".codecheck/excecoes.json (adicionado)",
                ".codecheck/regras.md (alterado)", ".codecheck/memoria.md (alterado)",
                ".semgrepignore (adicionado)", ".github/workflows/ci.yml (adicionado)",
                ".codecheck/semgrep/x.yaml (adicionado)",
                "regra de negócio confirmada alterada: R-001", "regra de negócio confirmada removida: R-002",
                "lição aprovada removida ou voltou a proposta: M-001",
                "@PublicEndpoint acrescentada em src/A.java", "@MaxQueries acrescentada em src/A.java",
                "@PublicEndpoint acrescentada em src/B.java");
    }

    @Test
    void semMudancaNaPoliticaNaoHaAviso() throws IOException {
        write(project, "src/A.java", "class A { int x; }\n");
        commitAll(project);
        PolicySource.Policy policy = fromBase("main");
        assertThat(policy.notes()).hasSize(1);
    }

    @Test
    void testeDaRegraTrocadoApareceComoAlterada() throws IOException {
        write(project, ".codecheck/regras.md", """
                ## R-001 — Preço no servidor

                - situacao: confirmada
                - teste: Outro#a

                ## R-002 — Só o dono vê

                - situacao: confirmada
                - teste: DonoTest#b
                """);
        commitAll(project);
        assertThat(fromBase("main").notes().get(1)).contains("regra de negócio confirmada alterada: R-001")
                .doesNotContain("R-002");
    }

    @ParameterizedTest
    @ValueSource(strings = {"naoexiste", "origin/main", "-x", "--upload-pack=x", "main; ls", ""})
    void referenciaInexistenteOuSuspeitaEErroDeConfiguracao(String ref) {
        assertThatThrownBy(() -> fromBase(ref)).isInstanceOf(ConfigException.class).hasMessageContaining("fetch-depth: 0");
    }

    @Test
    void baseSemPoliticaUsaADoPullRequestEAvisa() throws IOException {
        git(project, "checkout", "-q", "--orphan", "vazia");
        git(project, "rm", "-rf", "-q", ".");
        write(project, "LEIAME.md", "x\n");
        commitAll(project);
        git(project, "checkout", "-q", "pr");
        write(project, ".codecheck/config.json", "{\"naoSeAplica\":[{\"verificacao\":\"trivy\",\"motivo\":\"x\"}]}");
        PolicySource.Policy policy = PolicySource.fromBase(project, new SystemCommandRunner(), "vazia", TODAY);
        assertThat(policy.config().notApplicable()).containsKey("trivy");
        assertThat(policy.notes()).singleElement().asString().contains("primeira adoção");
    }

    @Test
    void configuracaoInvalidaNaBaseEErroQueCitaABase() throws IOException {
        git(project, "checkout", "-q", "main");
        write(project, ".codecheck/config.json", "{\"nada\":1}");
        commitAll(project);
        git(project, "checkout", "-q", "pr");
        assertThatThrownBy(() -> fromBase("main")).isInstanceOf(ConfigException.class)
                .hasMessageContaining("Política da base main");
    }
}

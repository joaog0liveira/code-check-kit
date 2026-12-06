package dev.codecheckkit.gate.scanners;

import static dev.codecheckkit.gate.support.FakeRunner.exit;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.support.Contexts;
import dev.codecheckkit.gate.support.FakeRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectPatternsTest {

    private static final String KIT = "{\"results\":[],\"errors\":[],\"paths\":{\"scanned\":[\"/src/A.java\"]}}";
    private static final String OWN_HIT = "{\"results\":[{\"check_id\":\"projeto-rules.%s\",\"path\":\"/src/A.java\","
            + "\"start\":{\"line\":3},\"extra\":{\"severity\":\"%s\"}}],\"errors\":[],\"paths\":{\"scanned\":[\"/src/A.java\"]}}";

    @TempDir
    Path project;

    private String own = "{\"results\":[],\"errors\":[],\"paths\":{\"scanned\":[\"/src/A.java\"]}}";
    private int ownExit = 0;
    private final FakeRunner runner = new FakeRunner(command -> {
        boolean mine = command.contains("/projeto-rules");
        Files.writeString(project.resolve(".codecheck/out/" + (mine ? "semgrep-projeto.json" : "semgrep.json")),
                mine ? own : KIT);
        return exit(mine ? ownExit : 0, "", "");
    });

    private void memory(String lessons) throws IOException {
        write(project, ".codecheck/memoria.md", lessons);
    }

    private static String lesson(String id, String status, String becomes) {
        return "## " + id + " — Padrão\n- tipo: defeito\n- situacao: " + status + "\n- virou: " + becomes + "\n\n";
    }

    private CheckResult scan() throws IOException {
        return new SemgrepScanner().run(Contexts.of(project, runner));
    }

    private long ownRuns() {
        return runner.commands.stream().filter(command -> command.contains("/projeto-rules")).count();
    }

    @Test
    void padraoAprovadoRodaApartePeloMontagemSomenteLeitura() throws IOException {
        memory(lesson("M-001", "aprovada", "padrao sem-sleep"));
        write(project, ".codecheck/semgrep/sem-sleep.yaml", "rules: []");
        own = OWN_HIT.formatted("sem-sleep", "ERROR");
        ownExit = 1;
        CheckResult result = scan();
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly("projeto:sem-sleep A.java:3");
        assertThat(ownRuns()).isEqualTo(1);
        var command = runner.commands.stream().filter(c -> c.contains("/projeto-rules")).findFirst().orElseThrow();
        assertThat(command).contains("--network", "none", "--metrics=off", "/out/semgrep-projeto.json")
                .anyMatch(part -> part.contains("target=/projeto-rules,readonly"))
                .anyMatch(part -> part.contains("target=/src,readonly"));
        assertThat(command).doesNotContain("--autofix");
        assertThat(project.resolve(".codecheck/out/regras-projeto/sem-sleep.yaml")).exists();
    }

    @Test
    void severidadesMaisAltasDoSemgrepTambemBarram() throws IOException {
        memory(lesson("M-001", "aprovada", "padrao sem-sleep"));
        write(project, ".codecheck/semgrep/sem-sleep.yaml", "rules: []");
        ownExit = 1;
        for (String severity : new String[] {"HIGH", "CRITICAL", "ERROR"}) {
            own = OWN_HIT.formatted("sem-sleep", severity);
            assertThat(scan().blocking()).as(severity).isTrue();
        }
        own = OWN_HIT.formatted("sem-sleep", "INFO");
        assertThat(scan().blocking()).isFalse();
    }

    @Test
    void regraDoProjetoQueNaoAnalisouNadaAvisa() throws IOException {
        memory(lesson("M-001", "aprovada", "padrao vazia"));
        write(project, ".codecheck/semgrep/vazia.yaml", "rules: []");
        own = "{\"results\":[],\"errors\":[],\"paths\":{\"scanned\":[]}}";
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isFalse();
        assertThat(result.evidence()).containsExactly(
                "as regras do projeto não analisaram nenhum arquivo: confira a linguagem e o padrão delas");
    }

    @Test
    void execucaoDoProjetoQuebradaMantemOResultadoDoKit() throws IOException {
        memory(lesson("M-001", "aprovada", "padrao quebrada"));
        write(project, ".codecheck/semgrep/quebrada.yaml", "rules: []");
        ownExit = 2;
        runner.commands.clear();
        CheckResult result = new SemgrepScanner().run(Contexts.of(project, new FakeRunner(command -> {
            boolean mine = command.contains("/projeto-rules");
            Files.writeString(project.resolve(".codecheck/out/" + (mine ? "semgrep-projeto.json" : "semgrep.json")),
                    mine ? own : "{\"results\":[{\"check_id\":\"rules.sql-concatenado\",\"path\":\"/src/A.java\","
                            + "\"start\":{\"line\":4},\"extra\":{\"severity\":\"ERROR\"}}],\"errors\":[],"
                            + "\"paths\":{\"scanned\":[\"/src/A.java\"]}}");
            return exit(mine ? 2 : 1, "", "");
        })));
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.evidence()).containsExactly("sql-concatenado A.java:4");
        assertThat(result.detail()).startsWith("Regras do projeto:");
    }

    @Test
    void severidadeMenorSoAvisa() throws IOException {
        memory(lesson("M-001", "aprovada", "padrao sem-sleep"));
        write(project, ".codecheck/semgrep/sem-sleep.yaml", "rules: []");
        own = OWN_HIT.formatted("sem-sleep", "WARNING");
        ownExit = 1;
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isFalse();
    }

    @Test
    void idIgualAoDoKitAparecePorAmbas() throws IOException {
        memory(lesson("M-001", "aprovada", "padrao sql-concatenado"));
        write(project, ".codecheck/semgrep/sql-concatenado.yaml", "rules: []");
        own = OWN_HIT.formatted("sql-concatenado", "ERROR");
        ownExit = 1;
        assertThat(scan().evidence()).containsExactly("projeto:sql-concatenado A.java:3");
    }

    @Test
    void licaoPropostaOuSemLicaoNaoRoda() throws IOException {
        memory(lesson("M-001", "proposta", "padrao um"));
        write(project, ".codecheck/semgrep/um.yaml", "rules: []");
        write(project, ".codecheck/semgrep/dois.yml", "rules: []");
        CheckResult result = scan();
        assertThat(ownRuns()).isZero();
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isFalse();
        assertThat(result.evidence()).containsExactly(
                "regra do projeto sem lição aprovada, não executada: dois.yml",
                "regra do projeto sem lição aprovada, não executada: um.yaml");
    }

    @Test
    void arquivoAusenteNaoConta() throws IOException {
        memory(lesson("M-001", "aprovada", "padrao sumiu"));
        Files.createDirectories(project.resolve(".codecheck/semgrep"));
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains("sumiu");
    }

    @Test
    void pastaAusenteNaoConta() throws IOException {
        memory(lesson("M-001", "aprovada", "padrao sumiu"));
        assertThat(scan().status()).isEqualTo(Status.NOT_RUN);
    }

    @Test
    void linkParaForaDoProjetoNaoConta(@TempDir Path outside) throws IOException {
        memory(lesson("M-001", "aprovada", "padrao fora"));
        Path secret = Files.writeString(outside.resolve("fora.yaml"), "rules: []");
        Files.createDirectories(project.resolve(".codecheck/semgrep"));
        try {
            Files.createSymbolicLink(project.resolve(".codecheck/semgrep/fora.yaml"), secret);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "Esta máquina não cria links simbólicos.");
        }
        assertThat(scan().status()).isEqualTo(Status.NOT_RUN);
        assertThat(ownRuns()).isZero();
    }

    @Test
    void juncaoDoWindowsParaForaDoProjetoNaoConta(@TempDir Path outside) throws IOException, InterruptedException {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"), "Junção só existe no Windows.");
        memory(lesson("M-001", "aprovada", "padrao fora"));
        Files.writeString(outside.resolve("fora.yaml"), "rules: []");
        Files.createDirectories(project.resolve(".codecheck"));
        Process mklink = new ProcessBuilder("cmd", "/c", "mklink", "/J",
                project.resolve(".codecheck/semgrep").toString(), outside.toString()).start();
        assumeTrue(mklink.waitFor() == 0, "Não foi possível criar a junção.");
        assertThat(scan().status()).isEqualTo(Status.NOT_RUN);
        assertThat(ownRuns()).isZero();
    }

    @Test
    void erroDaExecucaoDoProjetoNaoContaEEscondeSomenteAEla() throws IOException {
        memory(lesson("M-001", "aprovada", "padrao quebrada"));
        write(project, ".codecheck/semgrep/quebrada.yaml", "rules: []");
        ownExit = 2;
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).startsWith("Regras do projeto:");
    }

    @Test
    void semMemoriaNadaMudaParaOKit() throws IOException {
        assertThat(scan().status()).isEqualTo(Status.PASSED);
        assertThat(ownRuns()).isZero();
    }
}

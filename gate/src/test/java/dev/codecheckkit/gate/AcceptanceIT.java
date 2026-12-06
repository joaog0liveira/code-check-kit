package dev.codecheckkit.gate;

import static dev.codecheckkit.gate.support.Repos.commitAll;
import static dev.codecheckkit.gate.support.Repos.fakeToken;
import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.support.Fixtures;
import dev.codecheckkit.gate.support.Repos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AcceptanceIT {

    @TempDir
    Path temp;

    private record Run(int exit, String output) {}

    private Path project(String name) throws IOException {
        Path project = Repos.init(temp.resolve(name));
        Fixtures.copy("trivy/limpo", project);
        Fixtures.copy("semgrep/limpo", project.resolve("src"));
        withoutJavaTests(project);
        return project;
    }

    /** Estes exemplos não compilam: as verificações que dependem de testes são cobertas à parte. */
    private static void withoutJavaTests(Path project) throws IOException {
        write(project, ".codecheck/config.json", """
                { "naoSeAplica": [
                    { "verificacao": "testes", "motivo": "exemplo sem testes" },
                    { "verificacao": "padroes", "motivo": "exemplo sem testes" },
                    { "verificacao": "consultas", "motivo": "exemplo sem testes" },
                    { "verificacao": "regras", "motivo": "exemplo sem testes" } ] }
                """);
    }

    private Run check(Path project, Map<String, String> environment) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                "-jar", Path.of("target", "codecheck.jar").toAbsolutePath().toString(),
                "check", "--projeto", project.toString()));
        Path log = Files.createTempFile(temp, "saida", ".txt");
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().putAll(environment);
        Process process = builder.start();
        assertThat(process.waitFor(15, TimeUnit.MINUTES)).isTrue();
        return new Run(process.exitValue(), Files.readString(log, StandardCharsets.UTF_8));
    }

    private Run check(Path project) throws IOException, InterruptedException {
        return check(project, Map.of());
    }

    @Test
    void projetoLimpoComEspacoEAcentoPassa() throws Exception {
        Path project = project("projeto com espaço e ação");
        commitAll(project);
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isZero();
        assertThat(run.output()).contains("LIBERADO");
    }

    @Test
    void segredoBarraSemAparecerNaSaida() throws Exception {
        Path project = project("segredo");
        String token = fakeToken();
        write(project, "src/Chave.java", "class Chave { String t = \"" + token + "\"; }\n");
        commitAll(project);
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(1);
        assertThat(run.output()).contains("github-pat").doesNotContain(token);
        assertThat(Files.readString(project.resolve(".codecheck/out/summary.md"))).doesNotContain(token);
    }

    @Test
    void codigoVulneravelBarra() throws Exception {
        Path project = project("codigo");
        Fixtures.copy("semgrep/vulneravel", project.resolve("vulneravel"));
        commitAll(project);
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(1);
        assertThat(run.output()).contains("sql-concatenado");
    }

    @Test
    void dependenciaVulneravelBarra() throws Exception {
        Path project = Repos.init(temp.resolve("dependencia"));
        Fixtures.copy("trivy/vulneravel", project);
        Fixtures.copy("semgrep/limpo", project.resolve("src"));
        withoutJavaTests(project);
        commitAll(project);
        Run run = check(project);
        assertThat(run.exit()).as(run.output()).isEqualTo(1);
        assertThat(run.output()).contains("CVE-2021-44228");
    }

    @Test
    void semDockerBarraPorNaoTerRodado() throws Exception {
        Path project = project("sem-docker");
        commitAll(project);
        Run run = check(project, Map.of("DOCKER_HOST", "tcp://127.0.0.1:1"));
        assertThat(run.exit()).as(run.output()).isEqualTo(2);
        assertThat(run.output()).contains("não rodou");
    }
}

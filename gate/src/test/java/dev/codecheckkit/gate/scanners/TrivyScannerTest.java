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

class TrivyScannerTest {

    private static final String POM = """
            <project><groupId>ex</groupId><artifactId>app</artifactId><version>1</version>
              <dependencyManagement><dependencies>
                <dependency><groupId>g</groupId><artifactId>gerida-de-teste</artifactId><version>1</version><scope>test</scope></dependency>
              </dependencies></dependencyManagement>
              <dependencies>
                <dependency><groupId>g</groupId><artifactId>lib</artifactId></dependency>
                <dependency><groupId>g</groupId><artifactId>so-de-teste</artifactId><scope>test</scope></dependency>
                <dependency><groupId>g</groupId><artifactId>gerida-de-teste</artifactId></dependency>
                <dependency><groupId>${project.groupId}</groupId><artifactId>modulo</artifactId></dependency>
              </dependencies></project>""";

    private static final String MODULE = """
            <project><parent><groupId>ex</groupId><artifactId>app</artifactId><version>1</version></parent>
              <artifactId>modulo</artifactId></project>""";

    @TempDir
    Path project;

    private static String report(String packages, String vulnerabilities) {
        return "{\"Results\":[{\"Target\":\"pom.xml\",\"Class\":\"lang-pkgs\",\"Type\":\"pom\",\"Packages\":[" + packages
                + "],\"Vulnerabilities\":[" + vulnerabilities + "]}]}";
    }

    private static final String LIB = "{\"Name\":\"g:lib\",\"Version\":\"1.0\"}";

    private static String vulnerability(String severity) {
        return "{\"VulnerabilityID\":\"CVE-1\",\"PkgName\":\"g:lib\",\"InstalledVersion\":\"1.0\","
                + "\"FixedVersion\":\"1.1\",\"Severity\":\"" + severity + "\"}";
    }

    private void mavenProject() throws IOException {
        write(project, "pom.xml", POM);
        write(project, "modulo/pom.xml", MODULE);
    }

    private CheckResult scan(int code, String json, String stderr) throws IOException {
        return new TrivyScanner().run(Contexts.of(project, new FakeRunner(command -> {
            if (json != null) {
                Files.writeString(project.resolve(".codecheck/out/trivy.json"), json);
            }
            return exit(code, "", stderr);
        })));
    }

    private void assertNotRun(int code, String json, String stderr, String detail) throws IOException {
        CheckResult result = scan(code, json, stderr);
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains(detail);
    }

    @Test
    void rodaSoNoModoCompleto() {
        assertThat(new TrivyScanner().runsIn(Mode.QUICK)).isFalse();
        assertThat(new TrivyScanner().runsIn(Mode.FULL)).isTrue();
    }

    @Test
    void limpoComTodasAsDependenciasPassa() throws IOException {
        mavenProject();
        CheckResult result = scan(0, report(LIB, ""), "");
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.PASSED);
    }

    @Test
    void severidadeAltaBarra() throws IOException {
        mavenProject();
        CheckResult result = scan(10, report(LIB, vulnerability("HIGH")), "");
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly("CVE-1 g:lib@1.0 (corrigido em 1.1) pom.xml");
        assertThat(result.findings()).containsExactly(new dev.codecheckkit.gate.core.Finding("CVE-1", "pom.xml", 0, true,
                "CVE-1 g:lib@1.0 (corrigido em 1.1) pom.xml"));
        assertThat(result.findings()).containsExactly(new dev.codecheckkit.gate.core.Finding("CVE-1", "pom.xml", 0, true,
                "CVE-1 g:lib@1.0 (corrigido em 1.1) pom.xml"));
    }

    @Test
    void severidadeMediaSoAvisa() throws IOException {
        mavenProject();
        CheckResult result = scan(10, report(LIB, vulnerability("MEDIUM")), "");
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isFalse();
        assertThat(result.warnings()).isEqualTo(1);
        assertThat(result.findings()).isEmpty();
    }

    @Test
    void configuracaoInseguraBarraComLinha() throws IOException {
        write(project, "Dockerfile", "FROM x\nUSER root\n");
        CheckResult result = scan(10, "{\"Results\":[{\"Target\":\"Dockerfile\",\"Class\":\"config\",\"Misconfigurations\":["
                + "{\"ID\":\"DS-0002\",\"Severity\":\"HIGH\",\"Status\":\"FAIL\",\"CauseMetadata\":{\"StartLine\":2}}]}]}", "");
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly("DS-0002 Dockerfile:2");
        assertThat(result.findings()).containsExactly(new dev.codecheckkit.gate.core.Finding("DS-0002", "Dockerfile", 2, true, "DS-0002 Dockerfile:2"));
        assertThat(result.findings()).containsExactly(new dev.codecheckkit.gate.core.Finding("DS-0002", "Dockerfile", 2, true, "DS-0002 Dockerfile:2"));
    }

    @Test
    void comentarioDeSupressaoBarra() throws IOException {
        mavenProject();
        write(project, "Dockerfile", "FROM x\n#trivy:ignore:DS-0002\nUSER root\n");
        CheckResult result = scan(0, report(LIB, ""), "");
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence()).containsExactly("supressão não aceita Dockerfile:2");
    }

    @Test
    void dependenciaAusenteOuSemVersaoNaoConta() throws IOException {
        mavenProject();
        assertNotRun(0, report("", ""), "", "g:lib");
        assertNotRun(0, report("{\"Name\":\"g:lib\"}", ""), "", "g:lib");
        assertNotRun(0, report(LIB + ",{\"Name\":\"g:indireta\"}", ""), "", "g:indireta");
    }

    @Test
    void providedEOpcionalApareceComoNaoAnalisada() throws IOException {
        write(project, "pom.xml", """
                <project><groupId>ex</groupId><artifactId>app</artifactId><version>1</version><dependencies>
                  <dependency><groupId>g</groupId><artifactId>lib</artifactId></dependency>
                  <dependency><groupId>g</groupId><artifactId>servidor</artifactId><scope>provided</scope></dependency>
                  <dependency><groupId>g</groupId><artifactId>extra</artifactId><optional>true</optional></dependency>
                </dependencies></project>""");
        CheckResult result = scan(0, report(LIB, ""), "");
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isFalse();
        assertThat(result.warnings()).isEqualTo(2);
        assertThat(result.evidence()).containsExactly(
                "dependência não analisada pelo Trivy (provided): g:servidor",
                "dependência não analisada pelo Trivy (optional): g:extra");
    }

    @Test
    void usaOCacheMavenLocalSomenteParaLeitura(@TempDir Path cache) throws IOException {
        mavenProject();
        FakeRunner runner = new FakeRunner(command -> exit(1, "", ""));
        new TrivyScanner(cache).run(Contexts.of(project, runner));
        assertThat(runner.commands.getLast())
                .contains("type=bind,source=" + cache.toAbsolutePath() + ",target=/root/.m2/repository,readonly");
        new TrivyScanner(cache.resolve("nao-existe")).run(Contexts.of(project, runner));
        assertThat(runner.commands.getLast()).noneMatch(argument -> argument.contains("/root/.m2"));
    }

    @Test
    void erroDeRepositorioNaoConta() throws IOException {
        mavenProject();
        assertNotRun(0, report(LIB, ""),
                "x DEBUG [pom] Repository error err=\"g:sumiu:2 was not found in local/remote repositories\"\n", "g:sumiu:2");
    }

    @Test
    void gradleSemLockfileNaoConta() throws IOException {
        write(project, "build.gradle.kts", "");
        assertNotRun(0, "{\"Results\":[]}", "", "gradle.lockfile");
    }

    private static final String DOCKERFILE_ONLY = "{\"Results\":[{\"Target\":\"Dockerfile\",\"Class\":\"config\"}]}";

    @Test
    void packageJsonComDependenciasSemLockfileNaoConta() throws IOException {
        write(project, "web/package.json", "{\"dependencies\":{\"a\":\"1\"}}");
        write(project, "package-lock.json", "{}");
        assertNotRun(0, DOCKERFILE_ONLY, "", "web/package.json");
    }

    @Test
    void packageJsonComLockfileOuSemDependenciasPassa() throws IOException {
        write(project, "package.json", "{\"workspaces\":[\"pacotes/*\"]}");
        write(project, "yarn.lock", "");
        write(project, "pacotes/a/package.json", "{\"dependencies\":{\"a\":\"1\"}}");
        write(project, "solto/package.json", "{\"name\":\"sem-dependencias\"}");
        write(project, "outro/package.json", "{\"dependencies\":{\"a\":\"1\"}}");
        write(project, "outro/pnpm-lock.yaml", "");
        String analyzed = "{\"Results\":[{\"Target\":\"yarn.lock\",\"Packages\":[{\"Name\":\"a\",\"Version\":\"1\"}]},"
                + "{\"Target\":\"outro/pnpm-lock.yaml\",\"Packages\":[{\"Name\":\"a\",\"Version\":\"1\"}]}]}";
        assertThat(scan(0, analyzed, "").status()).isEqualTo(Status.PASSED);
        assertNotRun(0, DOCKERFILE_ONLY, "", "yarn.lock");
    }

    @Test
    void dotnetSemLockfileNaoContaMesmoComOutrosResultados() throws IOException {
        write(project, "api/Api.csproj", "<Project><ItemGroup><PackageReference Include=\"a\" /></ItemGroup></Project>");
        write(project, "Dockerfile", "FROM x\n");
        assertNotRun(0, DOCKERFILE_ONLY, "", "api/Api.csproj");
    }

    @Test
    void manifestoNaoAnalisadoDeDesenvolvimentoSoAvisa() throws IOException {
        write(project, "requirements-dev.txt", "pytest==8\n");
        CheckResult result = scan(0, DOCKERFILE_ONLY, "");
        assertThat(result.status()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isFalse();
        assertThat(result.evidence()).anyMatch(line -> line.contains("requirements-dev.txt"));
    }

    @Test
    void nadaAnalisadoNaoConta() throws IOException {
        write(project, "README.md", "x");
        assertNotRun(0, "{}", "", "Nada foi analisado");
    }

    @Test
    void saidaOuRelatorioInvalidoNaoConta() throws IOException {
        mavenProject();
        assertNotRun(1, report(LIB, ""), "", "saída 1");
        assertNotRun(10, report(LIB, ""), "", "saída 10");
        assertNotRun(0, report(LIB, vulnerability("HIGH")), "", "saída 0");
        Files.deleteIfExists(project.resolve(".codecheck/out/trivy.json"));
        assertNotRun(0, null, "", "relatório");
    }

    @Test
    void pomIlegivelNaoConta() throws IOException {
        write(project, "pom.xml", "<!DOCTYPE project [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><project>&x;</project>");
        assertNotRun(0, report(LIB, ""), "", "pom.xml");
    }
}

package dev.codecheckkit.gate.scanners;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DependencyCoverageTest {

    private static final String NEWTONSOFT = """
            <Project><ItemGroup><PackageReference Include="Newtonsoft.Json" Version="12.0.3" /></ItemGroup></Project>""";

    @TempDir
    Path project;

    /** Um resultado do Trivy: o arquivo analisado e os pacotes encontrados nele. */
    private static String target(String file, String... packages) {
        String list = Arrays.stream(packages).map(name -> "{\"Name\":\"" + name + "\",\"Version\":\"1\"}")
                .collect(Collectors.joining(","));
        return "{\"Target\":\"" + file + "\",\"Packages\":[" + list + "]}";
    }

    private static JsonNode results(String... targets) throws JsonProcessingException {
        return new ObjectMapper().readTree("[" + String.join(",", targets) + "]");
    }

    private List<Path> files() throws IOException {
        try (Stream<Path> paths = Files.walk(project)) {
            return paths.filter(Files::isRegularFile).map(project::relativize).toList();
        }
    }

    private DependencyCoverage.Gaps check(String... targets) throws IOException {
        return DependencyCoverage.check(project, files(), results(targets));
    }

    private void assertMissing(String fragment, String... targets) throws IOException {
        assertThat(check(targets).missing()).anySatisfy(gap -> assertThat(gap).contains(fragment));
    }

    private void assertCovered(String... targets) throws IOException {
        DependencyCoverage.Gaps gaps = check(targets);
        assertThat(gaps.missing()).isEmpty();
        assertThat(gaps.warnings()).isEmpty();
    }

    private void each(String manifest, String content, String lockName) throws IOException {
        write(project, "m/" + manifest, content);
        assertMissing("m/" + manifest);
        write(project, "m/" + lockName, "x");
        assertMissing("m/" + lockName);
        assertCovered(target("m/" + lockName, "qualquer"));
        Files.delete(project.resolve("m/" + manifest));
        Files.delete(project.resolve("m/" + lockName));
    }

    @Test
    void projetoDotnetSemLockfileNaoFicaCoberto() throws IOException {
        write(project, "api/Api.csproj", NEWTONSOFT);
        assertMissing("api/Api.csproj");
        assertThat(DependencyCoverage.missingLock(project, files())).contains("packages.lock.json");
    }

    @Test
    void lockfileDotnetPrecisaTerTodosOsPacotes() throws IOException {
        write(project, "api/Api.csproj", NEWTONSOFT);
        write(project, "api/packages.lock.json", "{}");
        assertCovered(target("api/packages.lock.json", "newtonsoft.json"));
        assertMissing("Newtonsoft.Json", target("api/packages.lock.json", "Outro"));
        assertMissing("api/packages.lock.json");
    }

    @Test
    void referenciaHerdadaDeDirectoryBuildPropsConta() throws IOException {
        write(project, "Directory.Build.props", NEWTONSOFT);
        write(project, "api/Api.fsproj", "<Project />");
        assertMissing("api/Api.fsproj");
    }

    @Test
    void projetoDotnetSemPacotesOuComPackagesConfigPassa() throws IOException {
        write(project, "vazio/Vazio.csproj", "<Project />");
        assertCovered();
        write(project, "antigo/Antigo.csproj", "<Project />");
        write(project, "antigo/packages.config", "<packages><package id=\"a\" version=\"1\" /></packages>");
        assertCovered(target("antigo/packages.config", "a"));
        assertMissing("antigo/packages.config");
    }

    @Test
    void cadaEcossistemaExigeLockfileAnalisado() throws IOException {
        each("package.json", "{\"dependencies\":{\"a\":\"1\"}}", "bun.lock");
        each("composer.json", "{\"require\":{\"php\":\">=8\",\"a/b\":\"1\"}}", "composer.lock");
        each("Cargo.toml", "[package]\nname=\"a\"\n[dependencies]\ntime=\"1\"\n", "Cargo.lock");
        each("Gemfile", "gem 'rack'\n", "Gemfile.lock");
        each("pubspec.yaml", "name: a\ndependencies:\n  http: 1.0.0\n", "pubspec.lock");
        each("Package.swift", ".package(url: \"x\", from: \"1.0.0\")", "Package.resolved");
        each("Podfile", "pod 'Alamofire'\n", "Podfile.lock");
        each("mix.exs", "defp deps do\n  [{:phoenix, \"~> 1.4\"}]\nend\n", "mix.lock");
        each("conanfile.txt", "[requires]\nzlib/1.2.11\n", "conan.lock");
        each("build.sbt", "libraryDependencies += \"a\" % \"b\" % \"1\"\n", "build.sbt.lock");
        each("Pipfile", "[packages]\ndjango = \"*\"\n", "Pipfile.lock");
        each("pyproject.toml", "[project]\nname=\"a\"\ndependencies = [\n  \"django\",\n]\n", "uv.lock");
        each("pyproject.toml", "[tool.poetry.dependencies]\npython = \"^3\"\ndjango = \"2\"\n", "poetry.lock");
    }

    @Test
    void setupPyExigeRequirementsComVersaoFixa() throws IOException {
        write(project, "setup.py", "setup(install_requires=['django'])");
        assertMissing("setup.py");
        write(project, "requirements.txt", "django==2.0\n");
        assertCovered(target("requirements.txt", "django"));
    }

    @Test
    void manifestoSemDependenciasNaoExigeNada() throws IOException {
        write(project, "package.json", "{\"devDependencies\":{\"a\":\"1\"}}");
        write(project, "composer.json", "{\"require\":{\"php\":\">=8\",\"ext-json\":\"*\"}}");
        write(project, "Cargo.toml", "[package]\nname=\"a\"\n[dependencies]\n");
        write(project, "pyproject.toml", "[project]\nname=\"a\"\ndependencies = []\n[tool.poetry.dependencies]\npython=\"^3\"\n");
        write(project, "pubspec.yaml", "name: a\n");
        write(project, "mix.exs", "def project, do: []\n");
        assertCovered();
    }

    @Test
    void lockfileNaRaizDoWorkspaceVale() throws IOException {
        write(project, "Cargo.toml", "[workspace]\nmembers=[\"a\"]\n");
        write(project, "Cargo.lock", "x");
        write(project, "a/Cargo.toml", "[dependencies]\ntime=\"1\"\n");
        assertCovered(target("Cargo.lock", "time"));
    }

    @Test
    void requirementsPrecisaFixarCadaPacote() throws IOException {
        write(project, "requirements.txt", """
                # comentário
                Django==2.0 \\
                    --hash=sha256:abc
                jinja2==2.10 ; python_version > "3"
                typing_extensions[x]==4.0
                -e .
                """);
        assertCovered(target("requirements.txt", "django", "Jinja2", "typing-extensions"));
        write(project, "requirements.txt", "django>=2.0\nflask\njinja2==2.10\n");
        List<String> missing = check(target("requirements.txt", "jinja2")).missing();
        assertThat(missing).hasSize(1);
        assertThat(missing.getFirst()).contains("django", "flask").doesNotContain("jinja2");
    }

    @Test
    void requirementsComOutroNomeNaoEAnalisado() throws IOException {
        write(project, "requirements-prod.txt", "django==2.0\n");
        write(project, "requirements/base.txt", "django==2.0\n");
        write(project, "requirements-dev.txt", "pytest==8\n");
        DependencyCoverage.Gaps gaps = check();
        assertThat(gaps.missing()).hasSize(2);
        assertThat(gaps.warnings()).singleElement().asString().contains("requirements-dev.txt");
    }

    @Test
    void referenciaPorUrlNoRequirementsSoAvisa() throws IOException {
        write(project, "requirements.txt", "git+https://exemplo/repo.git#egg=a\njinja2==2.10\n");
        DependencyCoverage.Gaps gaps = check(target("requirements.txt", "jinja2"));
        assertThat(gaps.missing()).isEmpty();
        assertThat(gaps.warnings()).hasSize(1);
        assertThat(gaps.warnings().getFirst()).doesNotContain("exemplo");
    }

    @Test
    void arquivoComNomeParecidoMasSemDependenciasNaoBarra() throws IOException {
        write(project, "docs/requirements-v2.txt", "O sistema deve permitir login.\nPrazo de entrega curto.\n");
        write(project, "stack.yaml", "version: \"3\"\nservices:\n  web:\n    image: x\n");
        assertCovered();
    }

    @Test
    void gerenciadorQueOTrivyNaoLeNuncaPassa() throws IOException {
        List<String> manifests = new ArrayList<>(List.of("vcpkg.json", "deno.json", "cpanfile", "a.cabal", "stack.yaml", "renv.lock"));
        write(project, "vcpkg.json", "{\"dependencies\":[\"zlib\"]}");
        write(project, "deno.json", "{\"imports\":{\"x\":\"npm:lodash@4\"}}");
        write(project, "cpanfile", "requires 'x';\n");
        write(project, "a.cabal", "build-depends: base\n");
        write(project, "stack.yaml", "resolver: lts\n");
        write(project, "renv.lock", "{}");
        List<String> missing = check().missing();
        assertThat(missing).hasSize(manifests.size());
        manifests.forEach(name -> assertThat(missing).anySatisfy(gap -> assertThat(gap).contains(name)));
    }

    @Test
    void lockfileDoGradleSemDependenciasNaoExigeResultado() throws IOException {
        write(project, "build.gradle", "");
        write(project, "gradle.lockfile", "# lock\nempty=compileClasspath\n");
        assertCovered();
        write(project, "gradle.lockfile", "a:b:1.0=compileClasspath\n");
        assertMissing("gradle.lockfile");
        assertCovered(target("gradle.lockfile", "a:b"));
    }
}

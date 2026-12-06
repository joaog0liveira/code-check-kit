package dev.codecheckkit.gate.scanners;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import dev.codecheckkit.gate.support.Contexts;
import dev.codecheckkit.gate.support.Repos;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Projetos fora do Java, com o Trivy de verdade. Nenhum usa Maven, então nada vai ao Maven Central. */
class EcosystemsIT {

    private static final String CSPROJ = """
            <Project Sdk="Microsoft.NET.Sdk"><ItemGroup>
              <PackageReference Include="Newtonsoft.Json" Version="12.0.3" />
            </ItemGroup></Project>
            """;

    @TempDir
    Path temp;

    private Path project;

    @BeforeEach
    void repository() throws IOException {
        project = Repos.init(temp.resolve("projeto"));
    }

    private CheckResult scan() throws IOException {
        return new TrivyScanner().run(Contexts.of(project, new SystemCommandRunner()));
    }

    private void dotnetAndNode() throws IOException {
        write(project, "api/Api.csproj", CSPROJ);
        write(project, "web/package.json", "{\"name\":\"web\",\"version\":\"1.0.0\",\"dependencies\":{\"lodash\":\"4.17.15\"}}");
        write(project, "web/package-lock.json", """
                {"name":"web","version":"1.0.0","lockfileVersion":3,"requires":true,"packages":{
                  "":{"name":"web","version":"1.0.0","dependencies":{"lodash":"4.17.15"}},
                  "node_modules/lodash":{"version":"4.17.15"}}}
                """);
    }

    @Test
    void dotnetSemLockfileNaoConta() throws IOException {
        dotnetAndNode();
        CheckResult result = scan();
        assertThat(result.status()).isEqualTo(Status.NOT_RUN);
        assertThat(result.detail()).contains("api/packages.lock.json");
    }

    @Test
    void dependenciasDeDotnetJavascriptEPythonSaoAnalisadas() throws IOException {
        dotnetAndNode();
        write(project, "api/packages.lock.json", """
                {"version":1,"dependencies":{"net8.0":{"Newtonsoft.Json":{"type":"Direct",
                  "requested":"[12.0.3, )","resolved":"12.0.3","contentHash":"x"}}}}
                """);
        write(project, "tarefas/requirements.txt", "jinja2==2.10 ; python_version >= \"3.0\"\nDjango==2.0\n");
        CheckResult result = scan();
        assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
        assertThat(result.blocking()).isTrue();
        assertThat(result.evidence())
                .anyMatch(line -> line.contains("Newtonsoft.Json@12.0.3"))
                .anyMatch(line -> line.contains("lodash@4.17.15"))
                .anyMatch(line -> line.contains("@2.10"));
    }
}

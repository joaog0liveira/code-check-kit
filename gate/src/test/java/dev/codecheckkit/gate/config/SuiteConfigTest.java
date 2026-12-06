package dev.codecheckkit.gate.config;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SuiteConfigTest {

    @TempDir
    Path project;

    private Config load(String tests) throws IOException {
        write(project, ".codecheck/config.json", "{\"testes\":" + tests.replace('\'', '"') + "}");
        return Config.load(project);
    }

    @Test
    void variasSuitesComPastaERelatorios() throws IOException {
        assertThat(load("{'suites':[{'nome':'api','pasta':'api','comando':['dotnet','test'],'relatorios':['r/*.xml']},"
                + "{'nome':'java','comando':['mvn','verify']}]}").suites()).containsExactly(
                new Suite("api", "api", List.of("dotnet", "test"), List.of("r/*.xml")),
                new Suite("java", "", List.of("mvn", "verify"), List.of()));
    }

    @Test
    void formatoAntigoAceitaRelatorios() throws IOException {
        assertThat(load("{'comando':['npm','test'],'relatorios':['junit.xml']}").suites())
                .containsExactly(new Suite("projeto", "", List.of("npm", "test"), List.of("junit.xml")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{'suites':[]}",
            "{'comando':['x'],'suites':[{'nome':'a','comando':['x']}]}",
            "{'relatorios':['a.xml'],'suites':[{'nome':'a','comando':['x']}]}",
            "{'suites':[null]}",
            "{'suites':[{'comando':['x']}]}",
            "{'suites':[{'nome':' ','comando':['x']}]}",
            "{'suites':[{'nome':'a'}]}",
            "{'suites':[{'nome':'a','comando':['x']},{'nome':'a','comando':['y']}]}",
            "{'suites':[{'nome':'a','pasta':'..','comando':['x']}]}",
            "{'suites':[{'nome':'a','pasta':'b/../../c','comando':['x']}]}",
            "{'suites':[{'nome':'a','pasta':'/etc','comando':['x']}]}",
            "{'suites':[{'nome':'a','pasta':'C:/fora','comando':['x']}]}",
            "{'suites':[{'nome':'a','pasta':'\\\\servidor\\\\x','comando':['x']}]}",
            "{'comando':['x'],'relatorios':[]}",
            "{'comando':['x'],'relatorios':['']}",
            "{'comando':['x'],'relatorios':[null]}",
            "{'comando':['x'],'relatorios':['../fora.xml']}",
            "{'comando':['x'],'relatorios':['/tmp/r.xml']}",
            "{'comando':['x'],'relatorios':['[']}"})
    void configuracaoInvalidaEErro(String tests) {
        assertThatThrownBy(() -> load(tests)).isInstanceOf(ConfigException.class).hasMessageContaining("config.json");
    }
}

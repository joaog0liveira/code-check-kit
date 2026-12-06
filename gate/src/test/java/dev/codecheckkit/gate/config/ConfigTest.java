package dev.codecheckkit.gate.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codecheckkit.annotations.RuleId;
import dev.codecheckkit.gate.core.Mode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigTest {

    @TempDir
    Path project;

    private Config loadWith(String json) throws IOException {
        Files.createDirectories(project.resolve(".codecheck"));
        Files.writeString(project.resolve(".codecheck/config.json"), json);
        return Config.load(project);
    }

    private void assertRejected(String json, String mentioned) {
        assertThatThrownBy(() -> loadWith(json)).isInstanceOf(ConfigException.class).hasMessageContaining(mentioned);
    }

    @Test
    void semArquivoUsaPadroes() {
        assertThat(Config.load(project).notApplicable()).isEmpty();
    }

    @Test
    void leVerificacaoNaoAplicavel() throws IOException {
        Config config = loadWith("""
                { "naoSeAplica": [ { "verificacao": "trivy", "motivo": "projeto sem dependências nem infraestrutura" } ] }
                """);
        assertThat(config.notApplicable()).containsEntry("trivy", "projeto sem dependências nem infraestrutura");
    }

    @Test
    void rejeitaJsonQuebrado() {
        assertRejected("{{", "config.json");
    }

    @Test
    void rejeitaChaveDesconhecida() {
        assertRejected("{ \"ignorar\": true }", "ignorar");
    }

    @Test
    void rejeitaVerificacaoDesconhecida() {
        assertRejected("{ \"naoSeAplica\": [ { \"verificacao\": \"trivi\", \"motivo\": \"x\" } ] }", "trivi");
    }

    @Test
    void rejeitaMotivoEmBranco() {
        assertRejected("{ \"naoSeAplica\": [ { \"verificacao\": \"trivy\", \"motivo\": \"  \" } ] }", "motivo");
    }

    @Test
    void rejeitaItemNuloOuArquivoVazio() {
        assertRejected("{ \"naoSeAplica\": [ null ] }", "naoSeAplica");
        assertRejected("null", "config.json");
    }

    @Test
    void leAsSecoesDeTestesPadroesEConsultas() throws IOException {
        Config config = loadWith("""
                { "testes": { "comando": ["mvnw", "verify"] },
                  "padroes": { "desligadas": [ { "regra": "injecao-por-campo", "motivo": "legado" } ], "congelar": true },
                  "consultas": { "maxRepetidas": 3, "maxTotal": 30 },
                  "naoSeAplica": [ { "verificacao": "consultas", "motivo": "sem banco" } ] }
                """);
        assertThat(config.suites()).containsExactly(new Suite("projeto", "", List.of("mvnw", "verify"), List.of()));
        assertThat(config.disabledRules()).containsEntry(RuleId.FIELD_INJECTION, "legado");
        assertThat(config.freeze()).isTrue();
        assertThat(config.maxRepeated()).isEqualTo(3);
        assertThat(config.maxTotal()).isEqualTo(30);
        assertThat(config.notApplicable()).containsKey("consultas");
        Config defaults = loadWith("{}");
        assertThat(defaults.suites()).isEmpty();
        assertThat(defaults.maxRepeated()).isEqualTo(5);
        assertThat(defaults.maxTotal()).isNull();
    }

    @Test
    void rejeitaRegraComandoOuLimiteInvalidos() {
        assertRejected("{\"padroes\":{\"desligadas\":[{\"regra\":\"nao-existe\",\"motivo\":\"x\"}]}}", "nao-existe");
        assertRejected("{\"padroes\":{\"desligadas\":[{\"regra\":\"injecao-por-campo\"}]}}", "motivo");
        assertRejected("{\"testes\":{\"comando\":[]}}", "comando");
        assertRejected("{\"testes\":{\"comando\":[\" \"]}}", "comando");
        assertRejected("{\"consultas\":{\"maxRepetidas\":0}}", "maxRepetidas");
        assertRejected("{\"consultas\":{\"maxTotal\":-1}}", "maxTotal");
    }

    @Test
    void interpretaOsModos() {
        assertThat(Mode.parse("rapido")).isEqualTo(Mode.QUICK);
        assertThat(Mode.parse("completo")).isEqualTo(Mode.FULL);
        assertThatThrownBy(() -> Mode.parse("tudo")).isInstanceOf(ConfigException.class).hasMessageContaining("tudo");
    }
}

package dev.codecheckkit.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codecheckkit.annotations.RuleId;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectConfigTest {

    @TempDir
    Path project;

    private void config(String json) throws IOException {
        Files.createDirectories(project.resolve(".codecheck"));
        Files.writeString(project.resolve(".codecheck/config.json"), json);
    }

    @Test
    void semArquivoUsaPadroes() {
        ProjectConfig config = ProjectConfig.find(project);
        assertThat(config.disabledRules()).isEmpty();
        assertThat(config.freeze()).isFalse();
        assertThat(config.maxRepeated()).isEqualTo(5);
        assertThat(config.maxTotal()).isNull();
    }

    @Test
    void pastaFilhaEncontraAConfiguracaoDaRaiz() throws IOException {
        config("""
                { "testes": { "comando": ["x"] }, "naoSeAplica": [],
                  "padroes": { "desligadas": [ { "regra": "injecao-por-campo", "motivo": "legado" } ], "congelar": true },
                  "consultas": { "maxRepetidas": 3, "maxTotal": 20 } }
                """);
        Path module = Files.createDirectories(project.resolve("modulo/sub"));
        ProjectConfig config = ProjectConfig.find(module);
        assertThat(config.disabledRules()).containsEntry(RuleId.FIELD_INJECTION, "legado").hasSize(1);
        assertThat(config.freeze()).isTrue();
        assertThat(config.maxRepeated()).isEqualTo(3);
        assertThat(config.maxTotal()).isEqualTo(20);
        assertThat(config.root()).isEqualTo(project.toAbsolutePath());
    }

    @Test
    void regraDesconhecidaOuSemMotivoFalha() throws IOException {
        config("{ \"padroes\": { \"desligadas\": [ { \"regra\": \"nao-existe\", \"motivo\": \"x\" } ] } }");
        assertThatThrownBy(() -> ProjectConfig.find(project)).hasMessageContaining("nao-existe");
        config("{ \"padroes\": { \"desligadas\": [ { \"regra\": \"injecao-por-campo\", \"motivo\": \" \" } ] } }");
        assertThatThrownBy(() -> ProjectConfig.find(project)).hasMessageContaining("motivo");
    }

    @Test
    void jsonQuebradoOuLimiteInvalidoFalha() throws IOException {
        config("{{");
        assertThatThrownBy(() -> ProjectConfig.find(project)).hasMessageContaining("config.json");
        config("{ \"consultas\": { \"maxRepetidas\": 0 } }");
        assertThatThrownBy(() -> ProjectConfig.find(project)).hasMessageContaining("maxRepetidas");
    }
}

package dev.codecheckkit.gate.rules;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codecheckkit.gate.config.ConfigException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class TestRefTest {

    @TempDir
    Path project;

    private List<TestRef> tests(String value) throws IOException {
        write(project, ".codecheck/regras.md", "## R-001 — regra\n\n- situacao: confirmada\n- teste: " + value + "\n");
        return RuleBook.read(project).orElseThrow().getFirst().tests();
    }

    @Test
    void formaSimplesEEntreAspasNaMesmaLinha() throws IOException {
        assertThat(tests("PedidoTest#soma, \"src/pedido.test.ts#não aceita valor negativo, nunca #1\" ,a.B#c"))
                .containsExactly(new TestRef("PedidoTest", "soma", false),
                        new TestRef("src/pedido.test.ts", "não aceita valor negativo, nunca #1", true),
                        new TestRef("a.B", "c", false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"a#b", "\"semcerquilha\"", "\"#b\"", "\"a#\"", "\"\"", "\"a#b\" sobra", "\"a#b\",",
            "x \"a#b\"", "a#b c", ""})
    void formatoInvalidoEErro(String value) {
        assertThatThrownBy(() -> tests(value)).isInstanceOf(ConfigException.class).hasMessageContaining("R-001");
    }
}

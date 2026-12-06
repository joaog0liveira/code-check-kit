package dev.codecheckkit.gate.memory;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codecheckkit.gate.config.ConfigException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MemoryBookTest {

    private static final String EXAMPLE = """
            # Memória do projeto

            Texto de apresentação, ignorado.

            ## M-001 — Preço sempre vem do servidor, já houve erro aqui
            - tipo: defeito
            - situacao: aprovada
            - origem: pessoa
            - evidencia: api/PedidoService.cs
            - virou: R-004

            Explicação livre.
            - Atenção: vale para cupom também.

            ## M-002 - A API usa .NET 8 e Entity Framework
            - tipo: contexto
            - situação: proposta

            ## M-003 — Consulta montada com texto
            - tipo: defeito
            - situacao: aprovada
            - virou: padrao sql-sem-parametro
            """;

    @TempDir
    Path project;

    private List<Lesson> read(String content) throws IOException {
        write(project, ".codecheck/regras.md", "## R-004 — Preço no servidor\n\n- situacao: rascunho\n");
        write(project, ".codecheck/memoria.md", content);
        return MemoryBook.read(project).orElseThrow();
    }

    private void assertRejected(String content, String mentioned) {
        assertThatThrownBy(() -> read(content)).isInstanceOf(ConfigException.class).hasMessageContaining(mentioned);
    }

    private static String lesson(String items) {
        return "## M-001 — Algo\n" + items;
    }

    @Test
    void semArquivoDevolveVazio() {
        assertThat(MemoryBook.read(project)).isEmpty();
    }

    @Test
    void leLicoesERegras() throws IOException {
        assertThat(read(EXAMPLE)).containsExactly(
                new Lesson("M-001", "Preço sempre vem do servidor, já houve erro aqui", "defeito", true, null, "R-004"),
                new Lesson("M-002", "A API usa .NET 8 e Entity Framework", "contexto", false, null, null),
                new Lesson("M-003", "Consulta montada com texto", "defeito", true, "sql-sem-parametro", null));
    }

    @Test
    void modeloVazioEhValido() throws IOException {
        Path template = Path.of("..", "templates", "memoria.md");
        write(project, ".codecheck/memoria.md", Files.readString(template, StandardCharsets.UTF_8));
        assertThat(MemoryBook.read(project).orElseThrow()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "- tipo: defeito\n- situacao: aprovda\n",
            "- tipo: sonho\n- situacao: proposta\n",
            "- tipo: defeito\n- situacao: proposta\n- origem: boato\n",
            "- tipo: defeito\n- situacao: proposta\n- virou: padrao ../fora\n",
            "- tipo: defeito\n- situacao: proposta\n- virou: padrao Maiuscula\n",
            "- tipo: defeito\n- situacao: proposta\n- virou: padrao a/b\n",
            "- tipo: defeito\n- situacao: proposta\n- virou: tudo\n",
            "- tipo: defeito\n- situacao: aprovada\n- virou: R-009\n",
            "- situacao: proposta\n",
            "- tipo: defeito\n",
            "- tipo: defeito\n- tipo: defeito\n- situacao: proposta\n",
            "- tipo: defeito\n- cor: azul\n- situacao: proposta\n",
            "- tipo: defeito\nsituacao: aprovada\n",
            "- tipo: defeito\n- situacao: proposta\ntexto sem linha em branco\n",
            "- tipo: defeito\n- situacao: proposta\n\nexplicação\n- situacao: aprovada\n",
            "- tipo: defeito\n- situacao: proposta\n\nexplicação\n* **situacao**: aprovada\n",
            "- tipo: defeito\n- situacao: proposta\n\n> virou: padrao x\n"})
    void lacoDeFormatoEhErroQueCitaALicao(String items) {
        assertRejected(lesson(items), "memoria.md");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "### M-001 — Algo\n- tipo: defeito\n- situacao: aprovada\n",
            "**M-001 — Algo**\n- tipo: defeito\n- situacao: aprovada\n",
            "M-001 — Algo\n- tipo: defeito\n- situacao: aprovada\n",
            "- M-001 — Algo\n- tipo: defeito\n- situacao: aprovada\n",
            "M-001\n-----\n- tipo: defeito\n- situacao: aprovada\n",
            "## M-001 Algo sem travessão\n- tipo: defeito\n- situacao: aprovada\n",
            "## Preço sem identificador\n- tipo: defeito\n- situacao: aprovada\n"})
    void tituloDisfarcadoEhErro(String content) {
        assertRejected(content, "título fora do formato");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Lição M-001: sem exit\n- tipo: defeito\n- situacao: aprovada\n",
            "**Lição M-001 — sem exit**\n- situacao: aprovada\n- virou: padrao x\n",
            "<h2>M-001 — sem exit</h2>\n- tipo: defeito\n- situacao: aprovada\n",
            "Texto\n\n* **situacao**: aprovada\n",
            "situacao: aprovada\n"})
    void itemAntesDoPrimeiroTituloEhErro(String content) {
        assertRejected(content, "antes do primeiro título");
    }

    @Test
    void identificadorRepetidoEhErro() {
        assertRejected(lesson("- tipo: defeito\n- situacao: proposta\n\n") + lesson("- tipo: defeito\n- situacao: proposta\n"),
                "repetido");
    }

    @Test
    void naoUtf8EhErro() throws IOException {
        Files.createDirectories(project.resolve(".codecheck"));
        Files.write(project.resolve(".codecheck/memoria.md"), new byte[] {'#', (byte) 0xE9, (byte) 0xFF, '\n'});
        assertThatThrownBy(() -> MemoryBook.read(project)).isInstanceOf(ConfigException.class).hasMessageContaining("UTF-8");
    }

    @Test
    void licaoPropostaPodeCitarRegraQueAindaNaoExiste() throws IOException {
        assertThat(read(lesson("- tipo: defeito\n- situacao: proposta\n- virou: R-009\n"))).hasSize(1);
    }
}

package dev.codecheckkit.gate.rules;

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

class RuleBookTest {

    private static final String EXAMPLE = """
            # Regras de negócio

            Texto de apresentação, ignorado.

            ## R-001 — O preço é sempre calculado no servidor
            - situacao: confirmada
            - origem: codigo
            - evidencia: PedidoService.java
            - teste: PedidoServiceTest#ignoraPreco, ex.OutroTest#tambem

            O valor enviado pelo cliente não é usado.
            - Atenção: vale para cupom também.

            ## R-002 - Só o dono vê o pedido
            - situação: rascunho
            - origem: documentação
            """;

    @TempDir
    Path project;

    private List<BusinessRule> read(String content) throws IOException {
        write(project, ".codecheck/regras.md", content);
        return RuleBook.read(project).orElseThrow();
    }

    private void assertRejected(String content, String mentioned) {
        assertThatThrownBy(() -> read(content)).isInstanceOf(ConfigException.class).hasMessageContaining(mentioned);
    }

    @Test
    void semArquivoDevolveVazio() {
        assertThat(RuleBook.read(project)).isEmpty();
    }

    @Test
    void leRegrasESeusTestes() throws IOException {
        List<BusinessRule> rules = read(EXAMPLE);
        assertThat(rules).containsExactly(
                new BusinessRule("R-001", "O preço é sempre calculado no servidor", true,
                        List.of("PedidoServiceTest#ignoraPreco", "ex.OutroTest#tambem")),
                new BusinessRule("R-002", "Só o dono vê o pedido", false, List.of()));
    }

    @Test
    void leArquivoSalvoComBomECrlf() throws IOException {
        Files.createDirectories(project.resolve(".codecheck"));
        Files.writeString(project.resolve(".codecheck/regras.md"), "﻿" + EXAMPLE.replace("\n", "\r\n"),
                StandardCharsets.UTF_8);
        assertThat(RuleBook.read(project).orElseThrow()).hasSize(2);
    }

    @Test
    void arquivoQueNaoEhUtf8EhErro() throws IOException {
        Files.createDirectories(project.resolve(".codecheck"));
        Files.write(project.resolve(".codecheck/regras.md"), "## R-1 — ação\n".getBytes(StandardCharsets.ISO_8859_1));
        assertThatThrownBy(() -> RuleBook.read(project)).isInstanceOf(ConfigException.class).hasMessageContaining("UTF-8");
    }

    @Test
    void erroDeDigitacaoNuncaEhIgnorado() {
        assertRejected("## R-001 — x\n- situacao: confimada\n", "R-001");
        assertRejected("## R-001 — x\n- origem: codigo\n", "situacao");
        assertRejected("## R-001 — x\n- situacao: confirmada\n- tese: A#b\n", "tese");
        assertRejected("## R-001 — x\n- situacao: confirmada\n- teste: A.b\n", "A.b");
        assertRejected("## R-001 — x\n- situacao: confirmada\n- origem: palpite\n", "palpite");
        assertRejected("## R-001 — x\n- situacao: rascunho\n- situacao: confirmada\n", "repetid");
        assertRejected("## R-001 — x\n- situacao: rascunho\n\n## R-001 — y\n- situacao: rascunho\n", "R-001");
        assertRejected("## Preço calculado no servidor\n- situacao: confirmada\n", "Preço");
        assertRejected("##R-002 — x\n- situacao: confirmada\n", "R-002");
        assertRejected("### R-003 — x\n- situacao: confirmada\n", "R-003");
    }

    @Test
    void itemSeparadoDoBlocoNaoSeperdeEmSilencio() {
        assertRejected("## R-001 — x\n- situacao: confirmada\n\nexplicação\n- teste: A#b\n", "teste");
    }
}

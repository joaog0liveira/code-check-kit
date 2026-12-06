package dev.codecheckkit.gate.tests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JUnitReportsTest {

    @TempDir
    Path temp;

    private static List<TestCaseResult> sample(String name) throws IOException, URISyntaxException {
        return JUnitReports.read(Path.of(JUnitReportsTest.class.getResource("/junit/" + name + ".xml").toURI()));
    }

    private static TestCaseResult passed(String type, String name) {
        return new TestCaseResult(type, name, "passou");
    }

    @Test
    void surefireComFalhaErroEPulado() throws Exception {
        assertThat(sample("surefire")).containsExactly(
                passed("ex.PedidoTest", "soma"),
                new TestCaseResult("ex.PedidoTest", "negativo(int)[1]", "falhou"),
                new TestCaseResult("ex.PedidoTest$Dentro", "*", "falhou"),
                new TestCaseResult("ex.PedidoTest", "depois", "pulado"));
    }

    @Test
    void formatosDeOutrasLinguagens() throws Exception {
        assertThat(sample("dotnet")).containsExactly(
                passed("Loja.Tests.PedidoTests", "NaoAceitaValorNegativo"),
                new TestCaseResult("Loja.Tests.PedidoTests", "Total(valor: 1)", "falhou"));
        assertThat(sample("pytest")).containsExactly(
                passed("tests.test_pedido.TestPedido", "test_total"),
                new TestCaseResult("tests.test_pedido", "test_negativo[-1]", "pulado"));
        assertThat(sample("jest")).extracting(TestCaseResult::name)
                .containsExactly("pedido não aceita valor negativo, nunca");
        assertThat(sample("vitest")).containsExactly(passed("src/pedido.test.ts", "pedido > soma itens #1"));
        assertThat(sample("node")).extracting(TestCaseResult::type, TestCaseResult::name, TestCaseResult::status)
                .containsExactly(tuple("test", "soma", "passou"), tuple("test", "solto", "falhou"));
        assertThat(sample("gotestsum")).containsExactly(passed("exemplo.com/loja", "TestTotal/negativo"));
        assertThat(sample("phpunit")).containsExactly(passed("Tests.PedidoTest", "testSoma"));
    }

    private void assertUnreadable(String content) throws IOException {
        Path file = Files.writeString(temp.resolve("r.xml"), content);
        assertThatThrownBy(() -> JUnitReports.read(file)).isInstanceOf(IOException.class)
                .hasMessageContaining("r.xml").hasMessageNotContaining("conteudo-secreto");
    }

    @Test
    void relatorioPerigosoOuQuebradoNaoELido() throws IOException {
        Path secret = Files.writeString(temp.resolve("fora.txt"), "conteudo-secreto");
        assertUnreadable("<!DOCTYPE testsuite [<!ENTITY x SYSTEM \"" + secret.toUri() + "\">]>"
                + "<testsuite><testcase classname=\"a\" name=\"&x;\"/></testsuite>");
        assertUnreadable("<!DOCTYPE testsuite><testsuite/>");
        assertUnreadable("<testsuite><testcase classname=\"conteudo-secreto\"");
        assertUnreadable("<testsuite></testsuite><testsuite/>");
        assertUnreadable("<html>conteudo-secreto</html>");
        assertUnreadable("");
    }

    @Test
    void relatorioGigantescoNaoELido() throws IOException {
        Path file = temp.resolve("grande.xml");
        try (RandomAccessFile big = new RandomAccessFile(file.toFile(), "rw")) {
            big.setLength(50L * 1024 * 1024 + 1);
        }
        assertThatThrownBy(() -> JUnitReports.read(file)).isInstanceOf(IOException.class).hasMessageContaining("50 MB");
    }
}

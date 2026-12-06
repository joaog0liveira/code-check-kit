package dev.codecheckkit.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

class PerTestEvidenceTest {

    @TempDir
    Path out;

    static class Exemplo {
        @Test
        void passa() {}

        @Test
        void falha() {
            throw new AssertionError("de propósito");
        }

        @Test
        @Disabled
        void desligado() {}

        @Test
        void abortado() {
            Assumptions.abort("sem ambiente");
        }

        @ParameterizedTest
        @ValueSource(ints = {1, 2})
        void varios(int n) {
            assertThat(n).isEqualTo(1);
        }
    }

    static class FalhaDepois {
        @org.junit.jupiter.api.AfterAll
        static void limpa() {
            throw new AssertionError("de propósito");
        }

        @Test
        void passa() {}
    }

    static class FonteQuebrada {
        static Stream<Integer> numeros() {
            return Stream.of(1, 2).peek(n -> {
                if (n == 2) {
                    throw new IllegalStateException("fonte");
                }
            });
        }

        @ParameterizedTest
        @org.junit.jupiter.params.provider.MethodSource("numeros")
        void usa(int n) {}
    }

    private String record(Class<?> type) throws IOException {
        var recorder = new ExecutionRecorder(Map.of("CODECHECK_OUT", out.toString()));
        LauncherFactory.create().execute(
                LauncherDiscoveryRequestBuilder.request().selectors(selectClass(type)).build(), recorder);
        StringBuilder text = new StringBuilder();
        try (Stream<Path> files = Files.list(out)) {
            for (Path file : files.toList()) {
                text.append(Files.readString(file));
            }
        }
        return text.toString();
    }

    @Test
    void falhaDaClasseFicaRegistrada() throws IOException {
        assertThat(record(FalhaDepois.class).lines())
                .anyMatch(line -> line.contains("FalhaDepois#*\"") && line.contains("\"falhou\""));
    }

    @Test
    void falhaDaFonteDeParametrosFicaRegistrada() throws IOException {
        assertThat(record(FonteQuebrada.class).lines())
                .anyMatch(line -> line.contains("FonteQuebrada#usa\"") && line.contains("\"falhou\""));
    }

    @Test
    void gravaUmaLinhaPorTeste() throws IOException {
        var recorder = new ExecutionRecorder(Map.of("CODECHECK_OUT", out.toString()));
        LauncherFactory.create().execute(
                LauncherDiscoveryRequestBuilder.request().selectors(selectClass(Exemplo.class)).build(), recorder);
        StringBuilder text = new StringBuilder();
        try (Stream<Path> files = Files.list(out)) {
            for (Path file : files.toList()) {
                text.append(Files.readString(file));
            }
        }
        String name = "dev.codecheckkit.test.PerTestEvidenceTest$Exemplo#";
        assertThat(text.toString().lines())
                .anyMatch(line -> line.contains(name + "passa\"") && line.contains("\"passou\""))
                .anyMatch(line -> line.contains(name + "falha\"") && line.contains("\"falhou\""))
                .anyMatch(line -> line.contains(name + "desligado\"") && line.contains("\"pulado\""))
                .anyMatch(line -> line.contains(name + "abortado\"") && line.contains("\"pulado\""))
                .anyMatch(line -> line.contains(name + "varios\"") && line.contains("\"falhou\""))
                .anyMatch(line -> line.contains("\"executados\""));
    }
}

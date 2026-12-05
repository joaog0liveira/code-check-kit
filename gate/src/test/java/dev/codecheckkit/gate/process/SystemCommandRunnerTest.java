package dev.codecheckkit.gate.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class SystemCommandRunnerTest {

    private final CommandRunner runner = new SystemCommandRunner();

    private static List<String> helper(String mode) {
        return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Helper.class.getName(), mode);
    }

    @Test
    void devolveCodigoESaidas() throws IOException {
        ProcessOutcome outcome = runner.run(helper("exit"), Duration.ofSeconds(30));
        assertThat(outcome.exitCode()).isEqualTo(7);
        assertThat(outcome.timedOut()).isFalse();
        assertThat(outcome.stdout()).contains("saida");
        assertThat(outcome.stderr()).contains("erro");
    }

    @Test
    void executavelInexistenteLancaIOException() {
        assertThatThrownBy(() -> runner.run(List.of("nao-existe-codecheck"), Duration.ofSeconds(5)))
                .isInstanceOf(IOException.class);
    }

    @Test
    void encerraProcessoQuePassaDoTempo() throws IOException {
        long start = System.nanoTime();
        ProcessOutcome outcome = runner.run(helper("sleep"), Duration.ofSeconds(2));
        assertThat(outcome.timedOut()).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(30));
    }

    @Test
    void saidaGrandeNaoTrava() throws IOException {
        ProcessOutcome outcome = runner.run(helper("big"), Duration.ofSeconds(60));
        assertThat(outcome.exitCode()).isZero();
        assertThat(outcome.stdout().length()).isGreaterThan(1_000_000);
    }

    public static class Helper {
        public static void main(String[] args) throws InterruptedException {
            switch (args[0]) {
                case "exit" -> {
                    System.out.println("saida");
                    System.err.println("erro");
                    System.exit(7);
                }
                case "sleep" -> Thread.sleep(60_000);
                default -> {
                    for (int i = 0; i < 30_000; i++) {
                        System.out.println("x".repeat(50));
                        System.err.println("y".repeat(50));
                    }
                }
            }
        }
    }
}

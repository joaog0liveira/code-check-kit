package dev.codecheckkit.gate;

import static dev.codecheckkit.gate.support.Repos.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.codecheckkit.gate.core.CheckResult;
import dev.codecheckkit.gate.core.GateDecision;
import dev.codecheckkit.gate.core.Mode;
import dev.codecheckkit.gate.core.Status;
import dev.codecheckkit.gate.process.SystemCommandRunner;
import dev.codecheckkit.gate.support.Fixtures;
import dev.codecheckkit.gate.support.Repos;
import dev.codecheckkit.gate.tests.ProjectTestsScanner;
import dev.codecheckkit.gate.tests.RulesScanner;
import dev.codecheckkit.gate.tests.TestRun;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Testes e regras de negócio com ferramentas de outras linguagens, sem baixar nada. */
class LanguagesIT {

    @TempDir
    Path temp;

    private static boolean available(String program) {
        try {
            return new SystemCommandRunner().run(List.of(program, "--version"), Duration.ofSeconds(20),
                    Path.of("").toAbsolutePath(), Map.of()).exitCode() == 0;
        } catch (IOException e) {
            return false;
        }
    }

    private static List<CheckResult> check(Path project) throws IOException {
        TestRun tests = new TestRun();
        GateDecision decision = new Gate(List.of(new ProjectTestsScanner(tests), new RulesScanner(tests)),
                new SystemCommandRunner()).check(project, Mode.FULL);
        return decision.results();
    }

    private void brokenRuleBarsAndFixedRuleReleases(String fixture, String source, String guard, String broken)
            throws IOException {
        Path project = Repos.init(temp.resolve("projeto"));
        Fixtures.copy("junit/" + fixture, project);
        assertThat(check(project)).allSatisfy(result ->
                assertThat(result.status()).as(result.detail() + result.evidence()).isEqualTo(Status.PASSED));

        String original = Files.readString(project.resolve(source));
        assertThat(original).contains(guard);
        write(project, source, original.replace(guard, broken));
        assertThat(check(project)).allSatisfy(result -> {
            assertThat(result.status()).as(result.detail()).isEqualTo(Status.FOUND);
            assertThat(result.blocking()).isTrue();
        });
        assertThat(check(project).get(1).evidence()).anyMatch(line -> line.startsWith("R-001"));
    }

    @Test
    void javascriptComOExecutorDeTestesDoNode() throws IOException {
        assumeTrue(available("node"), "Node não está instalado nesta máquina.");
        brokenRuleBarsAndFixedRuleReleases("node", "preco.js", "preco < 0", "false");
    }

    @Test
    void pythonComBibliotecaPadrao() throws IOException {
        assumeTrue(available("python"), "Python não está instalado nesta máquina.");
        brokenRuleBarsAndFixedRuleReleases("python", "preco.py", "preco < 0", "False");
    }
}

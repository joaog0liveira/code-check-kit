package dev.codecheckkit.gate.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codecheckkit.gate.config.ConfigException;
import dev.codecheckkit.gate.scanners.GitleaksScanner;
import dev.codecheckkit.gate.scanners.SemgrepScanner;
import dev.codecheckkit.gate.scanners.TrivyScanner;
import dev.codecheckkit.gate.tests.ArchitectureScanner;
import dev.codecheckkit.gate.tests.ProjectTestsScanner;
import dev.codecheckkit.gate.tests.QueryScanner;
import dev.codecheckkit.gate.tests.RulesScanner;
import dev.codecheckkit.gate.tests.TestRun;
import java.util.List;
import org.junit.jupiter.api.Test;

class ModeTest {

    @Test
    void preparadosEUmModoComNomeProprio() {
        assertThat(Mode.parse("preparados")).isEqualTo(Mode.STAGED);
        assertThat(Mode.STAGED.label()).isEqualTo("preparados");
        assertThatThrownBy(() -> Mode.parse("todos")).isInstanceOf(ConfigException.class).hasMessageContaining("preparados");
    }

    @Test
    void soOsSegredosRodamNoModoPreparados() {
        TestRun tests = new TestRun();
        List<Scanner> scanners = List.of(new GitleaksScanner(), new SemgrepScanner(), new TrivyScanner(),
                new ProjectTestsScanner(tests), new ArchitectureScanner(tests), new QueryScanner(tests), new RulesScanner(tests));
        assertThat(scanners.stream().filter(scanner -> scanner.runsIn(Mode.STAGED)).map(Scanner::id))
                .containsExactly("gitleaks");
    }
}

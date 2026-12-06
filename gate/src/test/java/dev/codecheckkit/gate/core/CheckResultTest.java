package dev.codecheckkit.gate.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class CheckResultTest {

    @Test
    void semAchadosEstruturadosPorPadrao() {
        assertThat(CheckResult.passed("a", 0).findings()).isEmpty();
        assertThat(CheckResult.found("a", true, 0, List.of("x")).findings()).isEmpty();
        assertThat(CheckResult.notRun("a", "x").findings()).isEmpty();
        assertThat(new CheckResult("a", Status.PASSED, false, 0, List.of(), "").findings()).isEmpty();
    }

    @Test
    void achadosFicamImutaveis() {
        Finding finding = new Finding("regra", "arquivo", 2, true, "regra arquivo:2");
        CheckResult result = CheckResult.found("a", true, 0, List.of("regra arquivo:2"), List.of(finding));
        assertThat(result.findings()).containsExactly(finding);
    }
}

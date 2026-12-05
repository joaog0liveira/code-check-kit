package dev.codecheckkit.gate.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class GateDecisionTest {

    private final CheckResult ok = CheckResult.passed("a", 0);
    private final CheckResult warn = CheckResult.found("b", false, 2, List.of());
    private final CheckResult bad = CheckResult.found("c", true, 0, List.of("x"));
    private final CheckResult missing = CheckResult.notRun("d", "docker");
    private final CheckResult na = CheckResult.notApplicable("e", "motivo");

    private static int exit(CheckResult... results) {
        return GateDecision.of(List.of(results)).exitCode();
    }

    @Test
    void liberaQuandoSoHaAprovadosAvisosENaoAplicaveis() {
        assertThat(exit(ok, warn, na)).isZero();
    }

    @Test
    void barraAchado() {
        assertThat(exit(ok, bad)).isEqualTo(1);
    }

    @Test
    void barraVerificacaoQueNaoRodou() {
        assertThat(exit(ok, missing)).isEqualTo(2);
        assertThat(exit(bad, missing)).isEqualTo(2);
    }

    @Test
    void nadaVerificadoNaoLibera() {
        assertThat(exit()).isEqualTo(2);
        assertThat(exit(na)).isEqualTo(2);
    }
}

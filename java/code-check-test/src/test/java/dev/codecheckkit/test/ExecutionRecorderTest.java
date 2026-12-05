package dev.codecheckkit.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;
import org.junit.platform.launcher.TestExecutionListener;

class ExecutionRecorderTest {

    @Test
    void oOuvinteEhDescobertoPeloJUnit() {
        assertThat(ServiceLoader.load(TestExecutionListener.class).stream().map(ServiceLoader.Provider::type))
                .contains(ExecutionRecorder.class);
    }

    @Test
    void osTestesDoProprioKitNaoContamComoTestesDoProjeto() {
        assertThat(ExecutionRecorder.fromKit("[engine:junit-jupiter]/[class:x.A]/[test-factory:codeCheck()]/[dynamic-test:#1]"))
                .isTrue();
        assertThat(ExecutionRecorder.fromKit("[engine:junit-jupiter]/[class:x.A]/[method:soma()]")).isFalse();
    }
}

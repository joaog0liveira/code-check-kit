package dev.codecheckkit.gate.process;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public interface CommandRunner {

    /** {@code workingDir} nulo mantém a pasta atual; {@code environment} acrescenta variáveis. */
    ProcessOutcome run(List<String> command, Duration timeout, Path workingDir, Map<String, String> environment)
            throws IOException;

    default ProcessOutcome run(List<String> command, Duration timeout) throws IOException {
        return run(command, timeout, null, Map.of());
    }
}
